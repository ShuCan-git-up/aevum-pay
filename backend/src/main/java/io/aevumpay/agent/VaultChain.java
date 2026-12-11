package io.aevumpay.agent;

import io.aevumpay.common.ApiException;
import io.aevumpay.config.AevumProperties;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.Hash;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.methods.request.Transaction;
import org.web3j.protocol.core.methods.response.EthCall;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.tx.RawTransactionManager;
import org.web3j.tx.response.PollingTransactionReceiptProcessor;
import org.web3j.utils.Numeric;

/** Reads AgentVault state and sends agentPay with the agent session key. */
@Service
public class VaultChain {

    private static final Logger log = LoggerFactory.getLogger(VaultChain.class);
    private static final BigInteger MIN_GAS_PRICE = BigInteger.valueOf(1_000_000_000L);

    static final Map<String, String> ERRORS = new HashMap<>();

    static {
        for (String sig : List.of(
                "NotOwner()", "ZeroAddress()", "InvalidAmount()", "InvalidPolicy()", "NotAgent(address)",
                "AgentExpired(address,uint64)", "OverPerPaymentCap(uint256,uint256)", "OverDailyCap(uint256,uint256)",
                "MerchantNotAllowed(address)", "InvoiceNotPayable(uint256,uint8)", "PayerMismatch(uint256,address)",
                "Overpayment(uint256,uint256,uint256)", "PartialNotAllowed(uint256)",
                "InsufficientVaultBalance(uint256,uint256)", "EnforcedPause()", "InvoiceNotFound(uint256)",
                "InvoiceExpired(uint256,uint64)", "NotPayer(uint256,address)", "ReentrancyGuardReentrantCall()")) {
            ERRORS.put(Hash.sha3String(sig).substring(0, 10), sig);
        }
    }

    private final Web3j web3j;
    private final AevumProperties chain;
    private final AgentProperties props;
    private final Credentials agent;
    private RawTransactionManager tx;

    public VaultChain(Web3j web3j, AevumProperties chain, AgentProperties props) {
        this.web3j = web3j;
        this.chain = chain;
        this.props = props;
        Credentials c = null;
        if (!props.getPrivateKey().isBlank()) {
            try {
                c = Credentials.create(props.getPrivateKey());
            } catch (Exception e) {
                log.warn("AGENT_PRIVATE_KEY is invalid; agent payments disabled");
            }
        }
        this.agent = c;
    }

    public String agentAddress() {
        return agent == null ? null : agent.getAddress().toLowerCase();
    }

    public boolean canSend() {
        return agent != null;
    }

    public PolicyChecker.VaultState state(String vault) throws Exception {
        String a = agentAddress() == null ? PolicyChecker.ZERO : agentAddress();
        String owner = address(call(vault, fn("owner")), 0);
        boolean paused = word(call(vault, fn("paused")), 0).signum() != 0;
        BigInteger balance = word(call(vault, fn("balance")), 0);
        byte[] p = call(vault, fn("policyOf", new Address(a)));
        BigInteger spent = word(call(vault, fn("spentToday", new Address(a))), 0);
        return new PolicyChecker.VaultState(
                vault.toLowerCase(), owner, paused, balance, a,
                word(p, 0).signum() != 0, word(p, 1).signum() != 0, word(p, 2).longValue(),
                word(p, 4), word(p, 5), spent);
    }

    public boolean merchantAllowed(String vault, String merchant) throws Exception {
        String a = agentAddress() == null ? PolicyChecker.ZERO : agentAddress();
        return word(call(vault, fn("merchantAllowed", new Address(a), new Address(merchant))), 0).signum() != 0;
    }

    /** Native tQDAY balance (wei) of the agent key; null when no agent key is configured. */
    public BigInteger agentNativeBalance() throws Exception {
        if (agent == null) return null;
        return web3j.ethGetBalance(agent.getAddress(), DefaultBlockParameterName.LATEST).send().getBalance();
    }

    public String owner(String vault) throws Exception {
        return address(call(vault, fn("owner")), 0);
    }

    /** eth_call agentPay from the agent key. Returns null when it would succeed, else the decoded error. */
    public String simulate(String vault, long invoiceId, BigInteger amount, byte[] memo) throws Exception {
        String data = FunctionEncoder.encode(payFn(invoiceId, amount, memo));
        EthCall r = web3j.ethCall(Transaction.createEthCallTransaction(agentAddress(), vault, data), DefaultBlockParameterName.LATEST).send();
        if (!r.isReverted() && !r.hasError()) return null;
        String raw = r.getError() != null && r.getError().getData() != null ? String.valueOf(r.getError().getData()) : r.getRevertReason();
        return decodeError(raw, r.getError() != null ? r.getError().getMessage() : r.getRevertReason());
    }

    public record Sent(String txHash, boolean success, long blockNumber, BigInteger gasUsed) {}

    public synchronized Sent agentPay(String vault, long invoiceId, BigInteger amount, byte[] memo) throws Exception {
        if (agent == null) throw ApiException.unavailable("AGENT_PRIVATE_KEY is not configured");
        if (tx == null) tx = new RawTransactionManager(web3j, agent, chain.getChainId());
        String data = FunctionEncoder.encode(payFn(invoiceId, amount, memo));
        BigInteger gasPrice = web3j.ethGasPrice().send().getGasPrice().max(MIN_GAS_PRICE);
        var est = web3j.ethEstimateGas(Transaction.createEthCallTransaction(agentAddress(), vault, data)).send();
        BigInteger gas = est.hasError() ? BigInteger.valueOf(400_000) : est.getAmountUsed().multiply(BigInteger.valueOf(13)).divide(BigInteger.TEN).add(BigInteger.valueOf(20_000));
        EthSendTransaction sent = tx.sendTransaction(gasPrice, gas, vault, data, BigInteger.ZERO);
        if (sent.hasError()) throw ApiException.badGateway(sent.getError().getMessage());
        return new Sent(sent.getTransactionHash(), false, -1, null);
    }

    public Sent waitFor(String txHash) throws Exception {
        TransactionReceipt r = new PollingTransactionReceiptProcessor(web3j, chain.getTxReceiptPollMs(), chain.getTxReceiptAttempts())
                .waitForTransactionReceipt(txHash);
        return new Sent(txHash, "0x1".equals(r.getStatus()), r.getBlockNumber().longValue(), r.getGasUsed());
    }

    public static byte[] memo(String instruction) {
        return Hash.sha3((instruction == null ? "" : instruction).getBytes(StandardCharsets.UTF_8));
    }

    static String decodeError(String data, String fallback) {
        if (data != null) {
            String d = data.replace("\"", "");
            int i = d.indexOf("0x");
            if (i >= 0 && d.length() >= i + 10) {
                String sel = d.substring(i, i + 10).toLowerCase();
                String sig = ERRORS.get(sel);
                if (sig != null) {
                    String name = sig.substring(0, sig.indexOf('('));
                    String args = d.substring(i + 10);
                    StringBuilder sb = new StringBuilder(name);
                    if (args.length() >= 64) {
                        sb.append('(');
                        for (int k = 0; k + 64 <= args.length() && k < 64 * 3; k += 64) {
                            if (k > 0) sb.append(", ");
                            BigInteger v = new BigInteger(args.substring(k, k + 64), 16);
                            sb.append(v.bitLength() > 100 ? "0x" + v.toString(16) : v.toString());
                        }
                        sb.append(')');
                    }
                    return sb.toString();
                }
            }
        }
        return fallback == null ? "execution reverted" : fallback;
    }

    private static Function payFn(long invoiceId, BigInteger amount, byte[] memo) {
        return new Function("agentPay",
                List.of(new Uint256(BigInteger.valueOf(invoiceId)), new Uint256(amount), new Bytes32(memo)), List.of());
    }

    private static Function fn(String name, org.web3j.abi.datatypes.Type<?>... args) {
        return new Function(name, List.of(args), List.<TypeReference<?>>of());
    }

    private byte[] call(String to, Function f) throws Exception {
        EthCall r = web3j.ethCall(Transaction.createEthCallTransaction(null, to, FunctionEncoder.encode(f)), DefaultBlockParameterName.LATEST).send();
        if (r.hasError() || r.isReverted() || r.getValue() == null || "0x".equals(r.getValue())) {
            throw new IllegalStateException("vault call " + f.getName() + " failed (is " + to + " an AgentVault?)");
        }
        return Numeric.hexStringToByteArray(r.getValue());
    }

    private static BigInteger word(byte[] raw, int i) {
        return new BigInteger(1, java.util.Arrays.copyOfRange(raw, i * 32, i * 32 + 32));
    }

    private static String address(byte[] raw, int i) {
        return Numeric.toHexString(java.util.Arrays.copyOfRange(raw, i * 32 + 12, i * 32 + 32)).toLowerCase();
    }
}
