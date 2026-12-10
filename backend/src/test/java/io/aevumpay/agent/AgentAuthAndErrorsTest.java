package io.aevumpay.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.Hash;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

class AgentAuthAndErrorsTest {

    static final String KEY = "59c6995e998f97a5a0044966f0945389dc9e86dae88c7a8412f4603b6b78690d";
    static final String VAULT = "0x00000000000000000000000000000000000000aa";

    static String sign(String msg) {
        Sign.SignatureData s = Sign.signPrefixedMessage(msg.getBytes(StandardCharsets.UTF_8), Credentials.create(KEY).getEcKeyPair());
        byte[] out = new byte[65];
        System.arraycopy(s.getR(), 0, out, 0, 32);
        System.arraycopy(s.getS(), 0, out, 32, 32);
        out[64] = s.getV()[0];
        return Numeric.toHexString(out);
    }

    @Test
    void ownerSignature_recovers() {
        String msg = OwnerAuth.message(VAULT, 1_800_000_000L);
        String signer = OwnerAuth.verify(msg, sign(msg), VAULT, 1_800_000_100L, 3600);
        assertEquals(Credentials.create(KEY).getAddress().toLowerCase(), signer);
    }

    @Test
    void ownerSignature_rejectsStaleOrOtherVault() {
        String msg = OwnerAuth.message(VAULT, 1_800_000_000L);
        String sig = sign(msg);
        assertThrows(IllegalArgumentException.class, () -> OwnerAuth.verify(msg, sig, VAULT, 1_800_007_200L, 3600));
        assertThrows(IllegalArgumentException.class, () -> OwnerAuth.verify(msg, sig, "0x00000000000000000000000000000000000000bb", 1_800_000_100L, 3600));
    }

    @Test
    void customErrors_decode() {
        String sel = Hash.sha3String("OverPerPaymentCap(uint256,uint256)").substring(0, 10);
        String data = sel + String.format("%064x", 25_000_000L) + String.format("%064x", 20_000_000L);
        assertEquals("OverPerPaymentCap(25000000, 20000000)", VaultChain.decodeError(data, "x"));
        assertEquals("EnforcedPause", VaultChain.decodeError(Hash.sha3String("EnforcedPause()").substring(0, 10), "x"));
        assertEquals("fallback", VaultChain.decodeError(null, "fallback"));
    }
}
