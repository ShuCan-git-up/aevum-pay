package io.aevumpay.agent;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentVaultRepository extends JpaRepository<AgentVaultEntity, Long> {

    boolean existsByVault(String vault);

    List<AgentVaultEntity> findByOwnerOrderByBlockNumberDesc(String owner);

    long count();
}
