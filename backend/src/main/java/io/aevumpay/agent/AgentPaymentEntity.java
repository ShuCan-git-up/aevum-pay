package io.aevumpay.agent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigInteger;
import java.time.Instant;

/** One AgentPaid event, indexed from any AgentVault. */
@Entity
@Table(name = "agent_payment", uniqueConstraints = @UniqueConstraint(columnNames = {"txHash", "logIndex"}))
public class AgentPaymentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 42)
    private String vault;

    @Column(nullable = false, length = 42)
    private String agent;

    private long chainInvoiceId;

    @Column(nullable = false, length = 42)
    private String merchant;

    @Column(nullable = false, precision = 38, scale = 0)
    private BigInteger amount;

    @Column(length = 66)
    private String memoHash;

    @Column(nullable = false, length = 66)
    private String txHash;

    private int logIndex;
    private long blockNumber;

    @Column(nullable = false)
    private Instant indexedAt = Instant.now();

    public Long getId() { return id; }
    public String getVault() { return vault; }
    public void setVault(String v) { vault = v; }
    public String getAgent() { return agent; }
    public void setAgent(String v) { agent = v; }
    public long getChainInvoiceId() { return chainInvoiceId; }
    public void setChainInvoiceId(long v) { chainInvoiceId = v; }
    public String getMerchant() { return merchant; }
    public void setMerchant(String v) { merchant = v; }
    public BigInteger getAmount() { return amount; }
    public void setAmount(BigInteger v) { amount = v; }
    public String getMemoHash() { return memoHash; }
    public void setMemoHash(String v) { memoHash = v; }
    public String getTxHash() { return txHash; }
    public void setTxHash(String v) { txHash = v; }
    public int getLogIndex() { return logIndex; }
    public void setLogIndex(int v) { logIndex = v; }
    public long getBlockNumber() { return blockNumber; }
    public void setBlockNumber(long v) { blockNumber = v; }
    public Instant getIndexedAt() { return indexedAt; }
}
