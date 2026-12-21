package cn.edu.ecnu.oomall.customer.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.customer.client.ProductBrief;
import cn.edu.ecnu.oomall.customer.client.ProductClient;
import cn.edu.ecnu.oomall.customer.domain.CartItem;
import cn.edu.ecnu.oomall.customer.repository.CartRepository;
import feign.RetryableException;

class CartServiceTest {
    private final CartRepository carts = mock(CartRepository.class);
    private final ProductClient products = mock(ProductClient.class);
    private final CartService service = new CartService(carts, products);

    @Test
    void rejectsInvalidQuantitiesAndOverflow() {
        assertThatThrownBy(() -> service.add(1L, 2L, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.update(1L, 3L, -1)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(carts, products);

        when(products.briefs(List.of(2L))).thenReturn(ApiResponse.ok(List.of(new ProductBrief(2L, "book", 100L, true))));
        when(carts.findByCustomerIdAndProductId(1L, 2L))
                .thenReturn(new CartItem(3L, 2L, 2147483648L, 100L));
        assertThatThrownBy(() -> service.add(1L, 2L, 1)).isInstanceOf(BusinessException.class);
    }

    @Test
    void unavailableMissingAndTimedOutProductsCannotBeAdded() {
        when(products.briefs(List.of(2L)))
                .thenReturn(ApiResponse.ok(List.of(new ProductBrief(2L, "book", 100L, false))))
                .thenReturn(ApiResponse.ok(List.of()))
                .thenThrow(mock(RetryableException.class));
        for (String code : List.of("PRODUCT_UNAVAILABLE", "PRODUCT_UNAVAILABLE", "PRODUCT_SERVICE_UNAVAILABLE")) {
            assertThatThrownBy(() -> service.add(1L, 2L, 1))
                    .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(code));
        }
        verifyNoInteractions(carts);
    }

    @Test
    void refreshesAllPricesInOneRequestAndKeepsOfflineItems() {
        when(carts.findByCustomerId(1L)).thenReturn(List.of(
                new CartItem(4L, 2L, 1, 100L), new CartItem(3L, 5L, 2, 200L)));
        when(products.briefs(List.of(2L, 5L)))
                .thenReturn(ApiResponse.ok(List.of(new ProductBrief(5L, "book", 220L, true))));

        var items = service.list(1L);

        assertThat(items.get(0).purchasable()).isFalse();
        assertThat(items.get(0).currentPrice()).isNull();
        assertThat(items.get(1).price()).isEqualTo(200L);
        assertThat(items.get(1).currentPrice()).isEqualTo(220L);
        verify(products).briefs(List.of(2L, 5L));
        verifyNoMoreInteractions(products);
    }

    @Test
    void cannotChangeAnotherCustomersItem() {
        when(carts.updateQuantity(1L, 3L, 2)).thenReturn(0);
        assertThatThrownBy(() -> service.update(1L, 3L, 2)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(products);
    }
}
