package io.github.openlog.openlog.adapter.servlet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;

import java.lang.reflect.Method;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.openlog.openlog.TestInvocations;
import io.github.openlog.openlog.context.AuditInvocation;

/**
 * 默认 {@code clientIp} 解析器：六级回退链（规格 §6.3、测试用例清单 TC-IP-01 ~ TC-IP-06）。
 *
 * <p>回退顺序是**写死的契约**：{@code X-Forwarded-For} → {@code Proxy-Client-IP} →
 * {@code WL-Proxy-Client-IP} → {@code HTTP_CLIENT_IP} → {@code HTTP_X_FORWARDED_FOR} →
 * {@code RemoteAddr}。顺序错了不会报错，只会静默记下错的地址——所以逐级都要有断言。
 *
 * <p><strong>开源说明：</strong>本类型属于 openlog 公开源码，
 * 仅允许学习、研究和非商业评估使用；商业使用须获得单独书面授权，详见项目根目录 LICENSE。</p>
 *
 * @author yihang
 * @version 0.0.1
 * @since 0.0.1
 * @date 2026-12-30
 * @license Openlog Non-Commercial Learning License 1.0
 */
class ServletClientIpResolverTest {

    private final ServletClientIpResolver resolver = new ServletClientIpResolver();

    /** 未 stub 的 {@code getHeader} 返回 null，正好用来构造"该级缺失"。 */
    private static HttpServletRequest requestWith(String header, String value) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader(header)).thenReturn(value);
        return request;
    }

    private static AuditInvocation invocation(HttpServletRequest request) {
        Method method = TestInvocations.method(ServletClientIpResolverTest.class, "fixture");
        return TestInvocations.withHostRequest(method, request);
    }

    void fixture() {
    }

    @Test
    @DisplayName("TC-IP-01 回退链顺序：五级头齐全时取优先级最高的 X-Forwarded-For")
    void highestPriorityHeaderWins() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-Forwarded-For")).thenReturn("1.1.1.1");
        when(request.getHeader("Proxy-Client-IP")).thenReturn("2.2.2.2");
        when(request.getHeader("WL-Proxy-Client-IP")).thenReturn("3.3.3.3");
        when(request.getHeader("HTTP_CLIENT_IP")).thenReturn("4.4.4.4");
        when(request.getHeader("HTTP_X_FORWARDED_FOR")).thenReturn("5.5.5.5");
        when(request.getRemoteAddr()).thenReturn("9.9.9.9");

        assertThat(resolver.resolveClientIp(invocation(request))).isEqualTo("1.1.1.1");
    }

    @Test
    @DisplayName("TC-IP-01b 回退链顺序：高优先级的缺失时，较低的胜出（Proxy-Client-IP 压过 HTTP_CLIENT_IP）")
    void lowerPriorityWinsWhenHigherMissing() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Proxy-Client-IP")).thenReturn("2.2.2.2");
        when(request.getHeader("HTTP_CLIENT_IP")).thenReturn("4.4.4.4");
        when(request.getRemoteAddr()).thenReturn("9.9.9.9");

        assertThat(resolver.resolveClientIp(invocation(request))).isEqualTo("2.2.2.2");
    }

    @Test
    @DisplayName("TC-IP-02 多级代理：只取首个 IP（最靠近客户端的那个）")
    void multiHopProxyTakesFirst() {
        HttpServletRequest request = requestWith("X-Forwarded-For", " 203.0.113.7 , 70.41.3.18, 150.172.238.178 ");

        assertThat(resolver.resolveClientIp(invocation(request))).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("TC-IP-03 某级为空白 -> 跳过该级继续下探")
    void blankHeaderIsSkipped() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-Forwarded-For")).thenReturn("   ");
        when(request.getHeader("Proxy-Client-IP")).thenReturn("2.2.2.2");

        assertThat(resolver.resolveClientIp(invocation(request))).isEqualTo("2.2.2.2");
    }

    @Test
    @DisplayName("TC-IP-04 全部头缺失 -> 落 RemoteAddr")
    void fallsBackToRemoteAddr() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("9.9.9.9");

        assertThat(resolver.resolveClientIp(invocation(request))).isEqualTo("9.9.9.9");
    }

    @Test
    @DisplayName("TC-IP-05 无 HTTP 上下文 -> 返回 null（不表态，交回链上其它解析器）")
    void noRequestYieldsNull() {
        assertThat(resolver.resolveClientIp(invocation(null))).isNull();
        // hostRequest() 返回的不是 HttpServletRequest（例如批处理把作业上下文当"宿主请求"）
        assertThat(resolver.resolveClientIp(TestInvocations.of(
                TestInvocations.method(ServletClientIpResolverTest.class, "fixture"), "not-a-request"))).isNull();
    }

    @Test
    @DisplayName("TC-IP-06 不覆写 userId / traceId（组件对\"用户是谁\"保持无知）")
    void doesNotResolveOtherFields() {
        AuditInvocation inv = invocation(mock(HttpServletRequest.class));

        assertThat(resolver.resolveUserId(inv)).isNull();
        assertThat(resolver.resolveTraceId(inv)).isNull();
    }
}
