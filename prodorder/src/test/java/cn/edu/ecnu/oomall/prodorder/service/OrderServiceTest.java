package cn.edu.ecnu.oomall.prodorder.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.prodorder.client.CustomerClient;
import cn.edu.ecnu.oomall.prodorder.client.ProductClient;
import cn.edu.ecnu.oomall.prodorder.client.ShopClient;
import cn.edu.ecnu.oomall.prodorder.domain.Order;
import cn.edu.ecnu.oomall.prodorder.repository.OrderRepository;

class OrderServiceTest {
    private final CustomerClient customers = mock(CustomerClient.class);
    private final ProductClient products = mock(ProductClient.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final OrderService service = new OrderService(orders, customers, products, mock(ShopClient.class),
            new TransactionTemplate(transactionManager), "token");
    private final List<Long> cartItemIds = List.of(1L);

    private void selectProduct(int stock) {
        when(customers.selections("token", new CustomerClient.SelectionRequest(11L, cartItemIds)))
                .thenReturn(ApiResponse.ok(List.of(new CustomerClient.Selection(20L, 1))));
        when(customers.address(11L, 3L)).thenReturn(ApiResponse.ok(new CustomerClient.Address("张三", "123", "上海")));
        when(products.snapshots("token", List.of(20L)))
                .thenReturn(ApiResponse.ok(List.of(new ProductClient.Product(20L, 7L, "编程入门", 120, stock))));
    }

    @Test
    void usesGeneratedIdForItemsWithoutReadingOrderAgain() {
        selectProduct(1);
        when(orders.insert(any())).thenAnswer(call -> call.getArgument(0, Order.class).withId(42L));

        OrderService.OrderDetail result = service.create(11L, cartItemIds, 3L, null, "request");

        assertThat(result.order().id()).isEqualTo(42L);
        var writes = inOrder(orders, products);
        writes.verify(orders).insert(any());
        writes.verify(orders).insertItems(42L, result.items());
        writes.verify(products).deduct(any(), any());
        verify(orders).findByRequest(11L, "request");
    }

    @Test
    void restoresStockWhenCommitFailsAfterDeduction() {
        selectProduct(1);
        when(orders.insert(any())).thenAnswer(call -> call.getArgument(0, Order.class).withId(42L));
        var commitFailure = new IllegalStateException("commit failed");
        doThrow(commitFailure).when(transactionManager).commit(any());

        assertThatThrownBy(() -> service.create(11L, cartItemIds, 3L, null, "request"))
                .isSameAs(commitFailure);

        var calls = inOrder(products, transactionManager, orders);
        calls.verify(products).deduct(any(), any());
        calls.verify(transactionManager).commit(any());
        calls.verify(orders).recordCompensation(any());
        calls.verify(products).restore(any(), any());
        calls.verify(orders).removeCompensation(any());
    }

    @Test
    void soldOutProductCannotBeOrderedEvenIfSearchStillShowsIt() {
        selectProduct(0);

        assertThatThrownBy(() -> service.create(11L, cartItemIds, 3L, null, "request"))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.code()).isEqualTo("STOCK_NOT_ENOUGH"));
        verify(products, never()).deduct(any(), any());
        verify(orders, never()).insert(any());
    }
}
