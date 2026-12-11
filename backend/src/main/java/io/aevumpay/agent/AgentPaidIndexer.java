package io.aevumpay.agent;

import io.aevumpay.chain.SyncCursorEntity;
import io.aevumpay.chain.SyncCursorRepository;
import io.aevumpay.config.AevumProperties;
import java.math.BigInteger;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.web3j.abi.EventEncoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Event;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameter;
import org.web3j.protocol.core.methods.request.EthFilter;
import org.web3j.protocol.core.methods.response.EthLog;
import org.web3j.protocol.core.methods.response.Log;

/**
 * Indexes AgentPaid from every AgentVault (filtered by topic, any address), behind the same
 * confirmation depth as the invoice indexer. Uses its own cursor row so the invoice sync is untouched.
 * The invoice status itself still comes from InvoicePaid via the existing indexer.
 */
@Component
public class AgentPaidIndexer {

    private static final Logger log = LoggerFactory.getLogger(AgentPaidIndexer.class);
    static final String CURSOR = "AgentVault";

    @SuppressWarnings({"rawtypes", "unchecked"})
    static final Event AGENT_PAID = new Event("AgentPaid", (List) List.of(
            TypeReference.create(Address.class, true),
            TypeReference.create(Uint256.class, true),
            TypeReference.create(Address.class, true),
            TypeReference.create(Uint256.class),
            TypeReference.create(Bytes32.class)));
    static final String TOPIC = EventEncoder.encode(AGENT_PAID).toLowerCase(Locale.ROOT);

    @SuppressWarnings({"rawtypes", "unchecked"})
    static final Event VAULT_CREATED = new Event("VaultCreated", (List) List.of(
            TypeReference.create(Address.class, true), TypeReference.create(Address.class, true)));
    static final String CREATED_TOPIC = EventEncoder.encode(VAULT_CREATED).toLowerCase(Locale.ROOT);

    private final Web3j web3j;
    private final AevumProperties chain;
    private final AgentProperties props;
    private final SyncCursorRepository cursors;
    private final AgentPaymentRepository payments;
    private final AgentVaultRepository vaults;

    public AgentPaidIndexer(Web3j web3j, AevumProperties chain, AgentProperties props, SyncCursorRepository cursors,
            AgentPaymentRepository payments, AgentVaultRepository vaults) {
        this.vaults = vaults;
        this.web3j = web3j;
        this.chain = chain;
        this.props = props;
        this.cursors = cursors;
        this.payments = payments;
    }

    @Scheduled(fixedDelayString = "${aevum.poll-interval-ms:3000}", initialDelay = 5000)
    public void poll() {
        if (props.getVaultAddress().isBlank() && props.getFactoryAddress().isBlank()) return;
        try {
            for (int i = 0; i < 10 && step(); i++) {
                // keep catching up
            }
        } catch (Exception e) {
            log.warn("AgentPaid poll failed: {}", e.toString());
        }
    }

    @Transactional
    boolean step() throws Exception {
        long head = web3j.ethBlockNumber().send().getBlockNumber().longValue();
        long safe = head - Math.max(chain.getConfirmations(), 0);
        SyncCursorEntity cursor = cursors.findById(CURSOR).orElseGet(() -> {
            SyncCursorEntity c = new SyncCursorEntity();
            c.setName(CURSOR);
            long start = props.getStartBlock() > 0 ? props.getStartBlock() : Math.max(0, safe - 5000);
            c.setLastBlock(start - 1);
            c.setLastBlockHash("");
            return cursors.save(c);
        });
        long from = cursor.getLastBlock() + 1;
        if (from > safe) return false;
        long to = Math.min(from + Math.max(chain.getLogBatchBlocks(), 1) - 1L, safe);
        EthFilter filter = new EthFilter(DefaultBlockParameter.valueOf(BigInteger.valueOf(from)),
                DefaultBlockParameter.valueOf(BigInteger.valueOf(to)), List.of());
        filter.addOptionalTopics(TOPIC, CREATED_TOPIC);
        EthLog res = web3j.ethGetLogs(filter).send();
        if (res.hasError()) throw new IllegalStateException(res.getError().getMessage());
        int n = 0;
        if (res.getLogs() != null) {
            for (EthLog.LogResult<?> r : res.getLogs()) {
                if (r.get() instanceof Log l && !l.isRemoved()) {
                    String t0 = l.getTopics() == null || l.getTopics().isEmpty() ? "" : l.getTopics().get(0).toLowerCase(Locale.ROOT);
                    if (CREATED_TOPIC.equals(t0) ? saveVault(l) : save(l)) n++;
                }
            }
        }
        cursor.setLastBlock(to);
        cursors.save(cursor);
        if (n > 0) log.info("indexed {} AgentPaid/VaultCreated in blocks {}-{}", n, from, to);
        return to < safe;
    }

    boolean save(Log l) {
        if (l.getTopics() == null || l.getTopics().size() < 4) return false;
        String txHash = l.getTransactionHash().toLowerCase(Locale.ROOT);
        int idx = l.getLogIndex().intValue();
        if (payments.existsByTxHashAndLogIndex(txHash, idx)) return false;
        String data = l.getData().substring(2);
        AgentPaymentEntity e = new AgentPaymentEntity();
        e.setVault(l.getAddress().toLowerCase(Locale.ROOT));
        e.setAgent(topicAddress(l.getTopics().get(1)));
        e.setChainInvoiceId(new BigInteger(l.getTopics().get(2).substring(2), 16).longValueExact());
        e.setMerchant(topicAddress(l.getTopics().get(3)));
        e.setAmount(new BigInteger(data.substring(0, 64), 16));
        e.setMemoHash("0x" + data.substring(64, 128));
        e.setTxHash(txHash);
        e.setLogIndex(idx);
        e.setBlockNumber(l.getBlockNumber().longValue());
        payments.save(e);
        return true;
    }

    /** Only trust VaultCreated from the configured factory; anyone can emit a look-alike event. */
    boolean saveVault(Log l) {
        String factory = props.getFactoryAddress();
        if (factory.isBlank() || !factory.equalsIgnoreCase(l.getAddress()) || l.getTopics().size() < 3) return false;
        String vault = topicAddress(l.getTopics().get(2));
        if (vaults.existsByVault(vault)) return false;
        AgentVaultEntity e = new AgentVaultEntity();
        e.setVault(vault);
        e.setOwner(topicAddress(l.getTopics().get(1)));
        e.setFactory(factory.toLowerCase(Locale.ROOT));
        e.setTxHash(l.getTransactionHash().toLowerCase(Locale.ROOT));
        e.setBlockNumber(l.getBlockNumber().longValue());
        vaults.save(e);
        return true;
    }

    private static String topicAddress(String topic) {
        return ("0x" + topic.substring(topic.length() - 40)).toLowerCase(Locale.ROOT);
    }
}
