package io.github.openlog.openlog.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;


import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.core.type.AnnotatedTypeMetadata;

import io.github.openlog.openlog.interceptor.OperationAuditInterceptor;

/**
 * 启停开关（规格 §3.2、测试用例清单 TC-EN-01 ~ TC-EN-02）。
 *
 * <p>开关的取值约定（默认开启、非法值按开启）已由 {@code OpenLogAutoConfigurationTest}
 * 覆盖；本类只补两件它没覆盖的事：<b>未配置时的默认语义</b>与<b>静态语义</b>。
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
class AuditEnabledConditionTest {

    private final AuditEnabledCondition condition = new AuditEnabledCondition();

    private boolean matchesWith(String value) {
        MockEnvironment environment = new MockEnvironment();
        if (value != null) {
            environment.setProperty(AuditEnabledCondition.KEY, value);
        }
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);
        return condition.matches(context, mock(AnnotatedTypeMetadata.class));
    }

    @Test
    @DisplayName("TC-EN-01 未配置该键 -> 开启（opt-out 语义：漏加参数的后果是审计照常工作）")
    void absentKeyMeansEnabled() {
        assertThat(matchesWith(null)).isTrue();
        assertThat(matchesWith("   ")).isTrue();
    }

    @Test
    @DisplayName("TC-EN-01b 取值矩阵：开启/关闭/非法值三组")
    void valueMatrix() {
        for (String on : new String[] {"true", "on", "yes", "1", "TRUE", "On", "YES"}) {
            assertThat(matchesWith(on)).as("%s 应开启", on).isTrue();
        }
        for (String off : new String[] {"false", "off", "no", "0", "FALSE", "Off"}) {
            assertThat(matchesWith(off)).as("%s 应关闭", off).isFalse();
        }
        for (String invalid : new String[] {"1x", "yesplease", "开", "tru"}) {
            assertThat(matchesWith(invalid))
                    .as("%s 是非法值，应【按开启处理】——一次拼写错误不得静默关掉审计", invalid).isTrue();
        }
    }

    @Test
    @DisplayName("TC-EN-03 「审计已关闭」的 INFO 只记一次，且文案含取值（规格 §10 的「且只记一次」）")
    void disabledInfoIsLoggedOnce() throws Exception {
        // 守卫是**静态**的（全 JVM 一次），而本类其它用例也会走到关闭分支
        // （valueMatrix 就调了 matchesWith("false")）——先反射置回未提示状态，
        // 否则本用例的通过与否会取决于 JUnit 的用例执行顺序。
        resetDisabledLogged();

        Logger logger = mock(Logger.class);
        AuditEnabledCondition condition = new AuditEnabledCondition(logger);

        assertThat(matches(condition, "false")).isFalse();
        assertThat(matches(condition, "off")).isFalse();
        assertThat(matches(condition, "0")).isFalse();

        // 三次关闭只落一条——每次求值都刷这条 INFO 等于把它变成噪音，而噪音等同于静默。
        verify(logger, times(1)).info(anyString(), eq("false"));
        // 开启与非法值的分支不经过这条 INFO（非法值另有自己的 WARN）。
        assertThat(matches(condition, "true")).isTrue();
        assertThat(matches(condition, "1x")).isTrue();
        verify(logger, times(1)).info(anyString(), eq("false"));
    }

    /** 反射把静态守卫置回"未提示"——只为本用例摆脱对执行顺序的依赖。 */
    private static void resetDisabledLogged() throws Exception {
        Field field = AuditEnabledCondition.class.getDeclaredField("DISABLED_LOGGED");
        field.setAccessible(true);
        ((AtomicBoolean) field.get(null)).set(false);
    }

    private static boolean matches(AuditEnabledCondition condition, String value) {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty(AuditEnabledCondition.KEY, value);
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);
        return condition.matches(context, mock(AnnotatedTypeMetadata.class));
    }

    @Test
    @DisplayName("TC-EN-02 静态语义：启动后再改配置值，装配结果不变（写进 configuration service 刷新不生效，必须重启）")
    void switchIsStaticAfterStartup() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OpenLogAutoConfiguration.class))
                .withPropertyValues("openlog.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(OperationAuditInterceptor.class);

                    // 模拟"改配置 + 触发刷新事件"：只更新 Environment，不重建上下文
                    // （configuration service 刷新正是这个形状——它不会重新评估 Condition）
                    context.getEnvironment().getPropertySources().addFirst(
                            new MapPropertySource("refreshed", Map.of("openlog.enabled", "false")));
                    assertThat(context.getEnvironment().getProperty("openlog.enabled")).isEqualTo("false");

                    assertThat(context)
                            .as("开关是静态的：运行期改值不生效，必须重启")
                            .hasSingleBean(OperationAuditInterceptor.class);
                });
    }
}
