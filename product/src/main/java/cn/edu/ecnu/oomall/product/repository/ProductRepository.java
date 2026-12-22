package cn.edu.ecnu.oomall.product.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.apache.ibatis.annotations.Param;

import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;
import cn.edu.ecnu.oomall.product.domain.ProductStatus;

public interface ProductRepository {
    void recordChange(Long id);

    List<ProductSnapshot> snapshots(@Param("after") long after, @Param("limit") int limit);

    int insert(Product product);

    Optional<Product> findById(Long id);

    Optional<Product> findByIdAndShopId(@Param("id") Long id, @Param("shopId") Long shopId);

    Optional<Product> findOnlineById(Long id);

    List<Product> findOnlineByIds(@Param("ids") List<Long> ids);

    List<Product> findOnlineProducts(@Param("name") String name, @Param("limit") int limit,
                                     @Param("offset") long offset);

    long countOnlineProducts(@Param("name") String name);

    List<Product> findByShopId(@Param("shopId") Long shopId, @Param("limit") int limit,
                               @Param("offset") long offset);

    long countByShopId(Long shopId);

    List<Product> findReviewQueue(@Param("status") ProductStatus status, @Param("name") String name,
                                  @Param("limit") int limit, @Param("offset") long offset);

    long countReviewQueue(@Param("status") ProductStatus status, @Param("name") String name);

    int updateDetail(Product product);

    int updateReview(Product product);

    int updateStatus(@Param("id") Long id, @Param("expectedStatus") ProductStatus expectedStatus,
                     @Param("status") ProductStatus status, @Param("updatedAt") Instant updatedAt);

    int deductStock(@Param("productId") Long productId, @Param("quantity") Integer quantity,
                    @Param("updatedAt") Instant updatedAt);
    
    int restoreStock(@Param("productId") Long productId, @Param("quantity") Integer quantity,
                     @Param("updatedAt") Instant updatedAt);
}
