package cn.edu.ecnu.oomall.prodorder.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.prodorder.client.CustomerClient;
import cn.edu.ecnu.oomall.prodorder.client.ProductClient;
import cn.edu.ecnu.oomall.prodorder.client.ShopClient;
import cn.edu.ecnu.oomall.prodorder.repository.OrderRepository;

class OrderServiceTest {
    @Test
    void soldOutProductCannotBeOrderedEvenIfSearchStillShowsIt() {
        CustomerClient customers = mock(CustomerClient.class);
        ProductClient products = mock(ProductClient.class);
        OrderRepository orders = mock(OrderRepository.class);
        OrderService service = new OrderService(orders, customers, products, mock(ShopClient.class),
                mock(TransactionTemplate.class), "token");
        List<Long> cart = List.of(1L);
        when(customers.selections("token", new CustomerClient.SelectionRequest(11L, cart)))
                .thenReturn(ApiResponse.ok(List.of(new CustomerClient.Selection(20L, 1))));
        when(customers.address(11L, 3L)).thenReturn(ApiResponse.ok(new CustomerClient.Address("张三", "123", "上海")));
        when(products.snapshots("token", List.of(20L)))
                .thenReturn(ApiResponse.ok(List.of(new ProductClient.Product(20L, 7L, "编程入门", 120, 0))));

        assertThatThrownBy(() -> service.create(11L, cart, 3L, null, "request"))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.code()).isEqualTo("STOCK_NOT_ENOUGH"));
        verify(products, never()).deduct(any(), any());
        verify(orders, never()).insert(any());
    }
}
