package io.aevumpay.agent;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Agent payments. Secrets (agent key, AI key) come from env only and are never logged. */
@ConfigurationProperties(prefix = "aevum.agent")
public class AgentProperties {

    /** Demo vault the console opens by default. */
    private String vaultAddress = "";
    /** AgentVaultFactory used by the "Create vault" button. */
    private String factoryAddress = "";
    /** Session key the backend agent signs agentPay with. Needs a little tQDAY for gas. */
    private String privateKey = "";
    /** First block to scan for AgentPaid events. */
    private long startBlock;
    private String aiApiKey = "";
    private String aiBaseUrl = "https://api.deepseek.com";
    private String aiModel = "deepseek-chat";
    private int aiTimeoutMs = 20_000;
    /** How long an owner's console authorization signature stays valid. */
    private long authMaxAgeSeconds = 12 * 3600L;

    // ---- Rate limits & gas protection (in-memory). 0 disables an individual limit.
    private boolean rateLimitEnabled = true;
    /** Per client IP, POST /agent/run (LLM parse), per minute. */
    private int ipRunPerMinute = 20;
    /** Per client IP, read-only agent endpoints (the /agent page polls vault + payments every 6 s), per minute. */
    private int ipReadPerMinute = 120;
    /** Per vault, real agentPay sends per hour. */
    private int vaultSendsPerHour = 10;
    /** All vaults together, real agentPay sends from the shared agent key per hour. */
    private int globalSendsPerHour = 60;
    /** Refuse real agentPay when the agent key holds less native tQDAY than this. */
    private BigDecimal minAgentGasBalance = new BigDecimal("0.005");

    public boolean isRateLimitEnabled() { return rateLimitEnabled; }
    public void setRateLimitEnabled(boolean v) { this.rateLimitEnabled = v; }
    public int getIpRunPerMinute() { return ipRunPerMinute; }
    public void setIpRunPerMinute(int v) { this.ipRunPerMinute = v; }
    public int getIpReadPerMinute() { return ipReadPerMinute; }
    public void setIpReadPerMinute(int v) { this.ipReadPerMinute = v; }
    public int getVaultSendsPerHour() { return vaultSendsPerHour; }
    public void setVaultSendsPerHour(int v) { this.vaultSendsPerHour = v; }
    public int getGlobalSendsPerHour() { return globalSendsPerHour; }
    public void setGlobalSendsPerHour(int v) { this.globalSendsPerHour = v; }
    public BigDecimal getMinAgentGasBalance() { return minAgentGasBalance; }
    public void setMinAgentGasBalance(BigDecimal v) { this.minAgentGasBalance = v; }

    public boolean aiConfigured() {
        return aiApiKey != null && !aiApiKey.isBlank();
    }

    public String getVaultAddress() { return vaultAddress; }
    public void setVaultAddress(String v) { this.vaultAddress = v == null ? "" : v.trim(); }
    public String getFactoryAddress() { return factoryAddress; }
    public void setFactoryAddress(String v) { this.factoryAddress = v == null ? "" : v.trim(); }
    public String getPrivateKey() { return privateKey; }
    public void setPrivateKey(String v) { this.privateKey = v == null ? "" : v.trim(); }
    public long getStartBlock() { return startBlock; }
    public void setStartBlock(long v) { this.startBlock = v; }
    public String getAiApiKey() { return aiApiKey; }
    public void setAiApiKey(String v) { this.aiApiKey = v == null ? "" : v.trim(); }
    public String getAiBaseUrl() { return aiBaseUrl; }
    public void setAiBaseUrl(String v) { this.aiBaseUrl = v == null || v.isBlank() ? "https://api.deepseek.com" : v.trim(); }
    public String getAiModel() { return aiModel; }
    public void setAiModel(String v) { this.aiModel = v == null || v.isBlank() ? "deepseek-chat" : v.trim(); }
    public int getAiTimeoutMs() { return aiTimeoutMs; }
    public void setAiTimeoutMs(int v) { this.aiTimeoutMs = v; }
    public long getAuthMaxAgeSeconds() { return authMaxAgeSeconds; }
    public void setAuthMaxAgeSeconds(long v) { this.authMaxAgeSeconds = v; }
}
