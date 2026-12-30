package io.github.openlog.openlog.interceptor;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;

import org.aspectj.lang.ProceedingJoinPoint;

import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.HostRequestLocator;

/**
 * {@link AuditInvocation} 的切面实现：把 {@link ProceedingJoinPoint} 摊成宿主无关的调用现场。
 *
 * <p><b>本类不 import 任何 Web 类型</b>：{@link #hostRequest()} 通过注入的
 * {@link HostRequestLocator} 链取得请求对象（默认实现 {@code ServletHostRequestLocator}
 * 在 {@code openlog.adapter.default}）。这样 E4 的"宿主差异只能出现在适配包"与
 * §2 依赖表把 {@code spring-web}/{@code jakarta.servlet-api} 归给适配包的归属同时成立。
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
public final class ProceedingJoinPointInvocation implements AuditInvocation {

    /** 定位器失败的告警键前缀（按实现类分键：同一个定位器只响一次）。 */
    private static final String KEY_LOCATOR_FAILURE = "locator-failure:";

    private final ProceedingJoinPoint joinPoint;
    private final Method method;
    private final List<HostRequestLocator> hostRequestLocators;

    /**
     * 定位器抛异常时的诊断出口；{@code null} ＝ 静默。入参是 <b>(键, 报文)</b>。
     *
     * <p><b>与 {@code HostContextResolverChain} 完全同构</b>（V3.32，review 反馈修正）：
     * 此前本类自带一个静态 {@code WarnOnce}，理由是"每次调用新建、去重只能放静态"。
     * 改成由调用方注入后，那条限制消失，而且——**两个包各写一套 warn-once 的重复被消除**，
     * "报什么、报几次"回到装配层一处决定。
     *
     * <p>顺带解决了一个更要紧的问题：静态 + 静态 logger 让这条告警<b>在测试里完全观测不到</b>
     * （测试类路径上没有 SLF4J provider），于是规格 §10 把它写成验收项、却没有任何用例覆盖。
     * 注入之后它可以被断言。
     */
    private final BiConsumer<String, String> diagnostic;

    /** 静默构造（默认）：行为与本类引入诊断出口之前逐字相同。 */
    public ProceedingJoinPointInvocation(ProceedingJoinPoint joinPoint,
                                         Method method,
                                         List<HostRequestLocator> hostRequestLocators) {
        this(joinPoint, method, hostRequestLocators, null);
    }

    /**
     * @param diagnostic 定位器抛异常时的诊断出口，入参为 {@code (定位器实现类名, 报文)}；
     *                   {@code null} ＝ 静默。本类<b>每次</b>都会调用它，去重由调用方负责。
     */
    public ProceedingJoinPointInvocation(ProceedingJoinPoint joinPoint,
                                         Method method,
                                         List<HostRequestLocator> hostRequestLocators,
                                         BiConsumer<String, String> diagnostic) {
        this.joinPoint = joinPoint;
        this.method = method;
        this.hostRequestLocators = hostRequestLocators == null
                ? Collections.emptyList()
                : List.copyOf(hostRequestLocators);
        this.diagnostic = diagnostic;
    }

    @Override
    public Method method() {
        return method;
    }

    @Override
    public Object[] args() {
        return joinPoint.getArgs();
    }

    @Override
    public Object target() {
        return joinPoint.getTarget();
    }

    /**
     * 沿定位器链取第一个非 {@code null} 结果；链为空时返回 {@code null}
     * （纯批处理宿主的正常状态，**不告警**）。
     *
     * <p>定位器抛异常按"不表态"处理，继续下探——与解析链同一口径。但<b>与解析链一样，
     * "按取不到处理"不等于"装作没发生"</b>（V3.32）：定位器一直抛时 {@code hostRequest()}
     * 恒为 {@code null}，{@code client_ip} 与链路号一起静默为空，而数据上与"非 Web 宿主"
     * 无法区分。故首次记一条 {@code WARN}（按定位器实现类分键）。
     *
     * <p>本类在 {@code interceptor} 包，**可以直接用 SLF4J**——不像 {@code context} 那样受
     * E5 的"仅依赖 JDK"约束（那里走 JDK 的 {@code Consumer} 出口）。
     */
    @Override
    public Object hostRequest() {
        for (HostRequestLocator locator : hostRequestLocators) {
            try {
                Object located = locator.locate(this);
                if (located != null) {
                    return located;
                }
            } catch (RuntimeException | LinkageError e) {
                // 不表态，继续下探（行为一字不变）；额外把这件事说给诊断出口。
                report(locator, e);
            }
        }
        return null;
    }

    /** 把"某个定位器抛出异常"报给诊断出口；出口为空则静默。 */
    private void report(HostRequestLocator locator, Throwable cause) {
        if (diagnostic == null) {
            return;
        }
        String type = locator.getClass().getName();
        try {
            diagnostic.accept(KEY_LOCATOR_FAILURE + type,
                    "宿主请求定位器执行失败，本次按「取不到」处理并继续下探（不影响业务）：定位器=" + type
                            + " -> " + cause
                            + "。后果：hostRequest() 将持续为 null，"
                            + "client_ip 与 trace_id 会一并取不到。");
        } catch (RuntimeException | LinkageError ignored) {
            // 诊断出口自己出问题不得反过来影响取值——与解析链同一口径。
        }
    }

    /**
     * 按下标取实参并收窄类型；下标越界或类型不符返回 {@code null}（<b>不抛异常</b>）——
     * 使用方常在解析器里顺手调它，抛异常会连带影响业务动作。
     */
    @Override
    public <T> T argAt(int index, Class<T> type) {
        Object[] args = joinPoint.getArgs();
        if (args == null || index < 0 || index >= args.length || type == null) {
            return null;
        }
        Object arg = args[index];
        return type.isInstance(arg) ? type.cast(arg) : null;
    }
}
