package io.aevumpay.agent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A vault created through AgentVaultFactory (VaultCreated event). */
@Entity
@Table(name = "agent_vault")
public class AgentVaultEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 42)
    private String vault;

    @Column(nullable = false, length = 42)
    private String owner;

    @Column(nullable = false, length = 42)
    private String factory;

    @Column(nullable = false, length = 66)
    private String txHash;

    private long blockNumber;

    @Column(nullable = false)
    private Instant indexedAt = Instant.now();

    public Long getId() { return id; }
    public String getVault() { return vault; }
    public void setVault(String v) { vault = v; }
    public String getOwner() { return owner; }
    public void setOwner(String v) { owner = v; }
    public String getFactory() { return factory; }
    public void setFactory(String v) { factory = v; }
    public String getTxHash() { return txHash; }
    public void setTxHash(String v) { txHash = v; }
    public long getBlockNumber() { return blockNumber; }
    public void setBlockNumber(long v) { blockNumber = v; }
}
