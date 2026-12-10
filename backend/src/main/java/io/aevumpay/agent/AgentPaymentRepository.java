package io.aevumpay.agent;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentPaymentRepository extends JpaRepository<AgentPaymentEntity, Long> {

    boolean existsByTxHashAndLogIndex(String txHash, int logIndex);

    List<AgentPaymentEntity> findTop50ByVaultOrderByBlockNumberDescLogIndexDesc(String vault);
}
