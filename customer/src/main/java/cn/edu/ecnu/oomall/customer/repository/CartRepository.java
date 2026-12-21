package cn.edu.ecnu.oomall.customer.repository;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import cn.edu.ecnu.oomall.customer.domain.CartItem;

public interface CartRepository {
    List<CartItem> findByCustomerId(@Param("customerId") Long customerId);

    CartItem findByCustomerIdAndProductId(@Param("customerId") Long customerId, @Param("productId") Long productId);

    List<CartItem> findSelected(@Param("customerId") Long customerId, @Param("ids") List<Long> ids);

    int add(@Param("customerId") Long customerId, @Param("productId") Long productId,
            @Param("quantity") int quantity, @Param("price") Long price);

    int updateQuantity(@Param("customerId") Long customerId, @Param("productId") Long productId,
                       @Param("quantity") int quantity);

    int deleteByIdAndCustomerId(@Param("id") Long id, @Param("customerId") Long customerId);
}
