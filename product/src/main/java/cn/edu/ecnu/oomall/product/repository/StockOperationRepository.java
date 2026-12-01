package cn.edu.ecnu.oomall.product.repository;

import org.apache.ibatis.annotations.Param;

import java.util.Optional;

import cn.edu.ecnu.oomall.product.domain.StockOperation;

public interface StockOperationRepository {
    boolean existsByOperationId(@Param("operationId") String operationId);

    boolean existsBySourceOperationId(@Param("sourceOperationId") String sourceOperationId);

    Optional<StockOperation> findByOperationId(@Param("operationId") String operationId);

    Optional<StockOperation> findByOperationIdForShare(@Param("operationId") String operationId);

    int insert(StockOperation operation);
}
