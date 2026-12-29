package cn.edu.ecnu.oomall.elasticsearch;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.ResourceAccessException;

import cn.edu.ecnu.oomall.core.exception.BusinessException;

@SpringBootTest(properties = "rocketmq.consumer.auto-start=false")
@AutoConfigureMockMvc
class ProductControllerTest {
    @Autowired MockMvc mvc;
    @MockBean StringRedisTemplate redis;
    @MockBean ProductIndex index;

    @Test
    void invalidSearchAndUnavailableIndex() throws Exception {
        mvc.perform(get("/products")).andExpect(status().isBadRequest());
        mvc.perform(get("/products").param("name", " ")).andExpect(status().isBadRequest());
        mvc.perform(get("/products").param("name", "书").param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/products").param("name", "书").param("size", "101")).andExpect(status().isBadRequest());
        when(index.search("书", null, 0, 10)).thenThrow(new ResourceAccessException("offline"));
        mvc.perform(get("/api/search/products").param("name", "书")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void cannotStartTwoRebuilds() {
        RebuildService service = new RebuildService(mock(ProductClient.class), index, task -> { });
        service.start();
        assertThatThrownBy(service::start).isInstanceOf(BusinessException.class);
    }

    @Test
    void onlyAdminCanManageRebuilds() throws Exception {
        String path = "/internal/products/rebuild";
        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        ValueOperations<String, String> sessions = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(sessions);
        when(sessions.get("session:merchant")).thenReturn("1:MERCHANT");
        when(sessions.get("session:admin")).thenReturn("2:PLATFORM_ADMIN");
        mvc.perform(post(path).header("X-Session-Id", "merchant")).andExpect(status().isForbidden());
        mvc.perform(get(path + "/missing").header("X-Session-Id", "admin")).andExpect(status().isNotFound());
    }
}
