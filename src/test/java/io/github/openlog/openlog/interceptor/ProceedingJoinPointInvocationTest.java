package io.github.openlog.openlog.interceptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.openlog.openlog.context.HostRequestLocator;

/**
 * 调用现场适配（规格 §5、§6.7）。
 *
 * <p>本类只有一处逻辑值得单独验：{@code hostRequest()} 的定位器链。<b>它此前在定位器抛异常时
 * 完全静默</b>——{@code hostRequest()} 恒为 {@code null}、{@code client_ip} 与链路号一起静默为空，
 * 而数据上与"非 Web 宿主"无法区分（V3.32 修）。取值行为不变，只是那件事被说出来了。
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
class ProceedingJoinPointInvocationTest {

    private static final Method METHOD = methodOf();

    private static Method methodOf() {
        try {
            return ProceedingJoinPointInvocationTest.class.getDeclaredMethod("sample", String.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unused")
    private void sample(String ignored) {
        // 只为拿一个 Method 实例
    }

    private static ProceedingJoinPoint joinPoint(Object... args) {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getArgs()).thenReturn(args);
        when(joinPoint.getTarget()).thenReturn(null);
        return joinPoint;
    }

    @Test
    @DisplayName("TC-PJP-01 定位器抛异常 -> 按「不表态」继续下探，后一个定位器仍能命中（行为不变）")
    void locatorFailureStillFallsThrough() {
        HostRequestLocator throwing = inv -> {
            throw new IllegalStateException("模拟宿主定位器故障");
        };
        HostRequestLocator provider = inv -> "located-request";

        ProceedingJoinPointInvocation invocation =
                new ProceedingJoinPointInvocation(joinPoint("a"), METHOD, List.of(throwing, provider));

        assertThat(invocation.hostRequest()).isEqualTo("located-request");
    }

    @Test
    @DisplayName("TC-PJP-02 定位器全抛异常 -> 返回 null 且【不冒泡到业务】")
    void locatorFailureDoesNotPropagate() {
        HostRequestLocator throwing = inv -> {
            throw new IllegalStateException("故障");
        };
        ProceedingJoinPointInvocation invocation =
                new ProceedingJoinPointInvocation(joinPoint("a"), METHOD, List.of(throwing));

        // 抛异常的话，它会从 AuditContextAssembler 一路冒到业务线程的 finally 里
        // ——审计是尽力而为，绝不能因为记录失败而影响业务动作。
        assertThatCode(invocation::hostRequest).doesNotThrowAnyException();
        assertThat(invocation.hostRequest()).isNull();
    }

    @Test
    @DisplayName("TC-PJP-03 定位器链为空（纯批处理宿主）-> 返回 null，不抛异常")
    void emptyLocatorChainYieldsNull() {
        ProceedingJoinPointInvocation noLocators =
                new ProceedingJoinPointInvocation(joinPoint("a"), METHOD, List.of());
        ProceedingJoinPointInvocation nullLocators =
                new ProceedingJoinPointInvocation(joinPoint("a"), METHOD, null);

        assertThat(noLocators.hostRequest()).isNull();
        assertThat(nullLocators.hostRequest()).as("null 入参按空链处理").isNull();
    }

    @Test
    @DisplayName("TC-PJP-05 定位器抛异常 -> 诊断出口收到 (定位器类名, 报文)，且【取值行为一字不变】")
    void locatorFailureIsReportedToDiagnostics() {
        HostRequestLocator throwing = inv -> {
            throw new IllegalStateException("模拟宿主定位器故障");
        };
        HostRequestLocator provider = inv -> "located-request";

        List<String> keys = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        ProceedingJoinPointInvocation invocation = new ProceedingJoinPointInvocation(
                joinPoint("a"), METHOD, List.of(throwing, provider),
                (key, message) -> {
                    keys.add(key);
                    messages.add(message);
                });

        // ① 取值行为不变：仍按"不表态"继续下探，后面的定位器照常命中（TC-PJP-01 守的就是这条）
        assertThat(invocation.hostRequest()).isEqualTo("located-request");

        // ② 但这件事被说出来了——否则"定位器一直抛"与"非 Web 宿主"在数据上完全一样
        //    （两条路都是 hostRequest() == null），运维无从区分。
        assertThat(keys).containsExactly("locator-failure:" + throwing.getClass().getName());
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0))
                .as("报文要含定位器类名与后果，否则收到告警也不知道去改哪")
                .contains(throwing.getClass().getName())
                .contains("client_ip");
    }

    @Test
    @DisplayName("TC-PJP-05b 不传诊断出口（默认构造）-> 静默，行为与引入本出口之前逐字相同")
    void defaultConstructorStaysSilent() {
        HostRequestLocator throwing = inv -> {
            throw new IllegalStateException("故障");
        };
        ProceedingJoinPointInvocation invocation =
                new ProceedingJoinPointInvocation(joinPoint("a"), METHOD, List.of(throwing));

        // 不抛异常、返回 null——既有调用方（含本类其它用例）不受影响。
        assertThat(invocation.hostRequest()).isNull();
    }

    @Test
    @DisplayName("TC-PJP-04 argAt 越界 / 类型不符 / 负下标 -> 一律返回 null，不抛异常")
    void argAtIsForgiving() {
        ProceedingJoinPointInvocation invocation =
                new ProceedingJoinPointInvocation(joinPoint("text"), METHOD, List.of());

        assertThat(invocation.argAt(0, String.class)).isEqualTo("text");
        String outOfRange = invocation.argAt(5, String.class);
        String negative = invocation.argAt(-1, String.class);
        Object wrongType = invocation.argAt(0, Integer.class);
        Object nullType = invocation.argAt(0, null);

        assertThat(outOfRange).as("越界").isNull();
        assertThat(negative).as("负下标").isNull();
        assertThat(wrongType).as("类型不符").isNull();
        assertThat(nullType).as("type 为 null").isNull();
    }
}
