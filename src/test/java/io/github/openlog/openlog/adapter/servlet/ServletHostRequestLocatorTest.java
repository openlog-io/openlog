package io.github.openlog.openlog.adapter.servlet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import jakarta.servlet.http.HttpServletRequest;

import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import io.github.openlog.openlog.TestInvocations;
import io.github.openlog.openlog.context.AuditInvocation;

/**
 * 默认宿主请求定位器（规格 §5、测试用例清单 TC-HRL-01 ~ TC-HRL-04）。
 *
 * <p>两处来源的<b>优先关系是契约</b>：方法实参最可靠（它一定属于本次调用），
 * {@code RequestContextHolder} 只是兜底——且它只在业务线程内有效。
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
class ServletHostRequestLocatorTest {

    private final ServletHostRequestLocator locator = new ServletHostRequestLocator();

    void fixture() {
    }

    private static Method fixtureMethod() {
        return TestInvocations.method(ServletHostRequestLocatorTest.class, "fixture");
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("TC-HRL-01 方法实参里有 HttpServletRequest -> 取实参")
    void locatesFromArguments() {
        HttpServletRequest fromArgs = mock(HttpServletRequest.class);
        AuditInvocation inv = TestInvocations.of(fixtureMethod(), "other", fromArgs);

        assertThat(locator.locate(inv)).isSameAs(fromArgs);
    }

    @Test
    @DisplayName("TC-HRL-02 实参没有但 RequestContextHolder 有 -> 取之")
    void fallsBackToRequestContextHolder() {
        HttpServletRequest fromContext = mock(HttpServletRequest.class);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(fromContext));
        AuditInvocation inv = TestInvocations.of(fixtureMethod(), "other");

        assertThat(locator.locate(inv)).isSameAs(fromContext);
    }

    @Test
    @DisplayName("TC-HRL-03 两者都没有 -> 返回 null（批处理 / 消息调用的正常状态）")
    void yieldsNullWhenAbsent() {
        assertThat(locator.locate(TestInvocations.of(fixtureMethod()))).isNull();
        assertThat(locator.locate(TestInvocations.of(fixtureMethod(), "only-a-string"))).isNull();
    }

    @Test
    @DisplayName("TC-HRL-04 两者都有时取实参（实参优先于线程上下文）")
    void argumentWinsOverRequestContextHolder() {
        HttpServletRequest fromArgs = mock(HttpServletRequest.class);
        HttpServletRequest fromContext = mock(HttpServletRequest.class);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(fromContext));

        assertThat(locator.locate(TestInvocations.of(fixtureMethod(), fromArgs))).isSameAs(fromArgs);
    }
}
