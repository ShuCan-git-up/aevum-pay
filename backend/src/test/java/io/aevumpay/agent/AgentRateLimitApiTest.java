package io.aevumpay.agent;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

/** 429 paths: per-IP (filter, before the controller), per-vault send limit, gas floor. */
@SpringBootTest(properties = {
        "aevum.agent.ip-run-per-minute=3",
        "aevum.agent.ip-read-per-minute=5",
        "aevum.agent.vault-sends-per-hour=1",
        "aevum.agent.global-sends-per-hour=100",
        "aevum.agent.min-agent-gas-balance=0.005"
})
@AutoConfigureMockMvc
class AgentRateLimitApiTest {

    static final String OWNER_KEY = "59c6995e998f97a5a0044966f0945389dc9e86dae88c7a8412f4603b6b78690d";
    static final String VAULT = "0x00000000000000000000000000000000000000aa";

    @Autowired MockMvc mvc;
    @MockitoBean AgentService agent;
    @MockitoBean VaultChain vaults;

    static String sign(String msg) {
        Sign.SignatureData s = Sign.signPrefixedMessage(msg.getBytes(StandardCharsets.UTF_8), Credentials.create(OWNER_KEY).getEcKeyPair());
        byte[] out = new byte[65];
        System.arraycopy(s.getR(), 0, out, 0, 32);
        System.arraycopy(s.getS(), 0, out, 32, 32);
        out[64] = s.getV()[0];
        return Numeric.toHexString(out);
    }

    static AgentService.RunResult planned() {
        return new AgentService.RunResult("planned", "Dry run", null, 1L, null, null, List.of());
    }

    @Test
    void dryRun_perIp_429BeforeAgentService() throws Exception {
        when(agent.run(any(), anyString(), anyBoolean())).thenReturn(planned());
        String body = "{\"instruction\":\"pay invoice #1\",\"vault\":\"" + VAULT + "\",\"dryRun\":true}";
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/api/v1/public/agent/run").header("X-Forwarded-For", "10.0.0.1")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        }
        mvc.perform(post("/api/v1/public/agent/run").header("X-Forwarded-For", "10.0.0.1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").value("rate_limited"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        verify(agent, times(3)).run(any(), anyString(), anyBoolean());
        // another client is not affected; a spoofed first XFF entry does not change the bucket (last entry wins)
        mvc.perform(post("/api/v1/public/agent/run").header("X-Forwarded-For", "10.0.0.1, 10.0.0.2")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }

    @Test
    void readEndpoints_perIp_429() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/api/v1/public/agent/config").header("X-Forwarded-For", "10.0.1.1")).andExpect(status().isOk());
        }
        mvc.perform(get("/api/v1/public/agent/config").header("X-Forwarded-For", "10.0.1.1"))
                .andExpect(status().isTooManyRequests());
    }

    String realBody() {
        String msg = OwnerAuth.message(VAULT, System.currentTimeMillis() / 1000);
        return "{\"instruction\":\"pay invoice #1\",\"vault\":\"" + VAULT + "\",\"authMessage\":\"" + msg.replace("\n", "\\n")
                + "\",\"authSignature\":\"" + sign(msg) + "\"}";
    }

    @Test
    void realRun_perVaultSendLimit_andGasFloor_429BeforeLlm() throws Exception {
        String owner = Credentials.create(OWNER_KEY).getAddress().toLowerCase();
        when(vaults.owner(VAULT)).thenReturn(owner);
        when(vaults.canSend()).thenReturn(true);
        when(agent.run(any(), anyString(), anyBoolean())).thenReturn(planned()); // no tx sent → reservation released

        // gas floor: 0.001 tQDAY < 0.005
        when(vaults.agentNativeBalance()).thenReturn(BigInteger.TEN.pow(15));
        mvc.perform(post("/api/v1/public/agent/run").header("X-Forwarded-For", "10.0.2.1")
                        .contentType(MediaType.APPLICATION_JSON).content(realBody()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("agent_gas_low"));
        verify(agent, never()).run(any(), anyString(), anyBoolean());

        // enough gas: passes, but no tx → slot released, so the next one also passes
        when(vaults.agentNativeBalance()).thenReturn(BigInteger.TEN.pow(17));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/public/agent/run").header("X-Forwarded-For", "10.0.2." + (10 + i))
                    .contentType(MediaType.APPLICATION_JSON).content(realBody())).andExpect(status().isOk());
        }

        // a sent tx keeps the slot: per-vault limit is 1/hour
        when(agent.run(any(), anyString(), anyBoolean())).thenReturn(
                new AgentService.RunResult("paid", "Paid", null, 1L, "0xabc", null, List.of()));
        mvc.perform(post("/api/v1/public/agent/run").header("X-Forwarded-For", "10.0.2.20")
                .contentType(MediaType.APPLICATION_JSON).content(realBody())).andExpect(status().isOk());
        mvc.perform(post("/api/v1/public/agent/run").header("X-Forwarded-For", "10.0.2.21")
                        .contentType(MediaType.APPLICATION_JSON).content(realBody()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("rate_limited_vault"));
        verify(agent, times(3)).run(any(), anyString(), anyBoolean());
    }
}
