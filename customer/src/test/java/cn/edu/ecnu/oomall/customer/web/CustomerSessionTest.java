package cn.edu.ecnu.oomall.customer.web;

import java.util.Optional;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import static org.assertj.core.api.Assertions.assertThat;

import cn.edu.ecnu.oomall.customer.config.SecurityConfig;
import cn.edu.ecnu.oomall.customer.domain.Customer;
import cn.edu.ecnu.oomall.customer.repository.AddressRepository;
import cn.edu.ecnu.oomall.customer.repository.CartRepository;
import cn.edu.ecnu.oomall.customer.repository.CustomerRepository;
import cn.edu.ecnu.oomall.customer.service.CustomerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CustomerController.class)
@Import({SecurityConfig.class, CustomerService.class})
class CustomerSessionTest {
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwords;
    @MockBean CustomerRepository customers;
    @MockBean AddressRepository addresses;
    @MockBean CartRepository carts;

    @Test
    void loginReplacesAnonymousSessionAndLogoutInvalidatesIt() throws Exception {
        Customer customer = new Customer("13800000001", passwords.encode("password1"), "Alice");
        customer.setId(17L);
        when(customers.findByMobile(customer.getMobile())).thenReturn(Optional.of(customer));
        MockHttpSession anonymous = new MockHttpSession();
        var result = mvc.perform(post("/api/auth/sessions").session(anonymous)
                        .contentType("application/json")
                        .content("{\"mobile\":\"13800000001\",\"password\":\"password1\"}"))
                .andExpect(status().isCreated()).andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(anonymous.isInvalid()).isTrue();
        assertThat(session.getId()).isNotEqualTo(anonymous.getId());
        mvc.perform(get("/api/auth/sessions/current").session(session)).andExpect(jsonPath("$.data").value(17));
        mvc.perform(get("/api/addresses").session(session)).andExpect(status().isOk());
        verify(addresses).countAllByCustomerId(17L);
        mvc.perform(delete("/api/addresses/99").session(session))
                .andExpect(status().isForbidden());
        verify(addresses).findByIdAndCustomerId(99L, 17L);
        verify(addresses, never()).deleteByIdAndCustomerId(99L, 17L);
        mvc.perform(delete("/api/auth/sessions/current").session(session))
                .andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/addresses")).andExpect(status().isUnauthorized());
    }

    @Test
    void merchantSessionCannotAccessCustomerAddresses() throws Exception {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(17L, null,
                AuthorityUtils.createAuthorityList("ROLE_MERCHANT")));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        mvc.perform(get("/api/addresses").session(session)).andExpect(status().isForbidden());
        verifyNoInteractions(addresses);
    }
}
