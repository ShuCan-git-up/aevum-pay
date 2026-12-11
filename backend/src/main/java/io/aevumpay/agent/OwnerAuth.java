package io.aevumpay.agent;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.web3j.crypto.Keys;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

/**
 * The owner signs one console-authorization message per session (personal_sign). The backend only
 * lets the agent spend from a vault when the signer is that vault's on-chain owner.
 */
public final class OwnerAuth {

    private static final Pattern VAULT = Pattern.compile("^Vault: (0x[0-9a-fA-F]{40})$", Pattern.MULTILINE);
    private static final Pattern ISSUED = Pattern.compile("^Issued: (\\d{9,12})$", Pattern.MULTILINE);

    private OwnerAuth() {}

    public static String message(String vault, long issued) {
        return "Aevum Pay agent console\nAuthorize the AI agent to act on my instructions for this vault.\nVault: "
                + vault.toLowerCase(Locale.ROOT) + "\nIssued: " + issued;
    }

    /** @return lower-case signer address, or throws IllegalArgumentException with a readable reason. */
    public static String verify(String message, String signature, String vault, long now, long maxAgeSeconds) {
        if (message == null || signature == null) throw new IllegalArgumentException("owner signature missing");
        Matcher v = VAULT.matcher(message);
        Matcher t = ISSUED.matcher(message);
        if (!v.find() || !t.find()) throw new IllegalArgumentException("malformed authorization message");
        if (!v.group(1).equalsIgnoreCase(vault)) throw new IllegalArgumentException("authorization is for a different vault");
        long issued = Long.parseLong(t.group(1));
        if (issued > now + 120 || now - issued > maxAgeSeconds) throw new IllegalArgumentException("authorization expired, sign again");
        byte[] sig = Numeric.hexStringToByteArray(signature);
        if (sig.length != 65) throw new IllegalArgumentException("bad signature length");
        byte vByte = sig[64];
        if (vByte < 27) vByte += 27;
        Sign.SignatureData data = new Sign.SignatureData(vByte, java.util.Arrays.copyOfRange(sig, 0, 32), java.util.Arrays.copyOfRange(sig, 32, 64));
        try {
            BigInteger key = Sign.signedPrefixedMessageToKey(message.getBytes(StandardCharsets.UTF_8), data);
            return ("0x" + Keys.getAddress(key)).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            throw new IllegalArgumentException("signature does not recover");
        }
    }
}
