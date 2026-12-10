package io.aevumpay.agent;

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
