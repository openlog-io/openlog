package io.github.openlog.openlog.context;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * 解析链的求值实现：<b>逐字段沿链取第一个非 {@code null} 结果</b>（规格 §5）。
 *
 * <p>链的<b>顺序</b>由装配方给定（自动配置按固定三级拼装：声明里的 {@code List} 顺序 →
 * 容器内 bean 的 {@code @Order} → 默认实现排链尾）。本类只管"怎么问"，不管"问谁先"。
 *
 * <p><b>{@code null} ＝ "我不表态"</b>，因此<b>无法用 {@code null} 显式清空</b>某个默认值；
 * 有此需求时在解析器里返回<b>空字符串</b>（非 {@code null}，链即停止，下游按空值处理）。
 *
 * <p><b>安全加固</b>：任一解析器抛出的异常按"取不到"处理，<b>不得冒泡到业务线程</b>。
 *
 * <p><b>但"按取不到处理"不等于"装作没发生"</b>（V3.32）：解析器一直抛异常时，{@code user_id}
 * 恒为空、{@code user_type} 恒为 {@code SYSTEM}，而<b>这与"宿主没写解析器"在数据上完全一样</b>
 * ——没有信号就无法区分"批处理的正常状态"与"宿主的解析器坏了"。因此本类提供一个可选的诊断出口
 * （见 {@link #HostContextResolverChain(List, BiConsumer)}），由装配方决定怎么报、报几次。
 *
 * <p>对照组就在同一个组件里：{@code interceptor.ResultJudge.resolveQuietly} 对"宿主的判定代码
 * 抛异常"是按实现类分键 {@code WARN} 一次的。同类问题不能一个有告警、一个没有。
 *
 * <p>本类只依赖 JDK（{@code openlog.context} 不声明任何第三方依赖，E5）——<b>正因如此，
 * 诊断出口是 JDK 的 {@link BiConsumer} 而不是 SLF4J</b>：本包连 logger 都不许引。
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
public final class HostContextResolverChain {

    private final List<HostContextResolver> chain;

    /**
     * 解析器抛异常时的诊断出口；{@code null} ＝ 静默。入参是 <b>(键, 报文)</b>。
     *
     * <p><b>为什么带"键"</b>：报文里含异常文本（每次可能不同），拿它当去重键会<b>每次都报</b>
     * ——"只提示一次"必须能按<b>解析器实现类</b>去重，这个键由本类给出，交给出口决定怎么用。
     *
     * <p><b>为什么是 {@code BiConsumer} 而不是 {@code Logger}</b>：E5 要求 {@code context}
     * 仅依赖 JDK，本包连 logger 都不许引；且"要不要告警、用什么门面、只报一次还是每次都报"
     * 是<b>装配方</b>的决定，不是本类的。
     */
    private final BiConsumer<String, String> diagnostic;

    /** 静默构造（默认）：行为与本类引入诊断出口之前逐字相同。 */
    public HostContextResolverChain(List<HostContextResolver> chain) {
        this(chain, null);
    }

    /**
     * @param diagnostic 解析器抛异常时的诊断出口，入参为 {@code (解析器实现类名, 报文)}；
     *                   {@code null} ＝ 静默。本类<b>每次</b>都会调用它，去重由调用方负责。
     */
    public HostContextResolverChain(List<HostContextResolver> chain, BiConsumer<String, String> diagnostic) {
        this.chain = chain == null ? Collections.emptyList() : List.copyOf(chain);
        this.diagnostic = diagnostic;
    }

    /** {@code user_id}：链上无人提供时为 {@code null} → {@code user_type = SYSTEM}。 */
    public String resolveUserId(AuditInvocation inv) {
        return first(inv, "resolveUserId",
                // 后果**按字段各写各的**：三个字段里只有这个会牵连"操作主体被记错"，
                // 而那是唯一一个需要运维半夜起来处理的后果——不点名就等于让他猜。
                "操作主体会被记为 SYSTEM，与「宿主根本没实现该方法」在数据上无法区分",
                HostContextResolver::resolveUserId);
    }

    /** {@code client_ip}：语义是"操作发起地址"，不是"客户端地址"。 */
    public String resolveClientIp(AuditInvocation inv) {
        return first(inv, "resolveClientIp",
                "审计记录将无法回答「这次操作从哪来」",
                HostContextResolver::resolveClientIp);
    }

    /** 链路号：<b>优先于</b>声明里的表达式（取不到时由声明表达式或 {@code NONE} 继续兜底）。 */
    public String resolveTraceId(AuditInvocation inv) {
        return first(inv, "resolveTraceId",
                "审计记录将无法与链路日志对齐",
                HostContextResolver::resolveTraceId);
    }

    /**
     * 链上是否<b>至少有一个</b>解析器能提供 {@code userId}。
     *
     * <p>启动校验用（规格 §3.1、§7）：已是 Web 宿主（注册了 Servlet 默认实现）却无人提供
     * {@code userId} 时，必须告警——否则"真实的人工操作被静默记成系统操作"。
     *
     * <p>判据是<b>反射看有没有覆写</b> {@code resolveUserId}，而不是"调一次看返回值"：
     * 启动时没有调用现场，而 {@code null} 又是合法的"我不表态"，两者无法区分。
     * 覆写者（含匿名类）的 {@code getDeclaringClass()} 不是 {@link HostContextResolver} 本身。
     */
    public boolean hasUserIdProvider() {
        for (HostContextResolver resolver : chain) {
            try {
                Method method = resolver.getClass().getMethod("resolveUserId", AuditInvocation.class);
                if (!HostContextResolver.class.equals(method.getDeclaringClass())) {
                    return true;
                }
            } catch (NoSuchMethodException | RuntimeException e) {
                // 探测失败按"不能提供"处理：多一条告警不会漏掉问题，少一条会静默出错。
            }
        }
        return false;
    }

    /** 链上解析器个数（供启动日志核对）。 */
    public int size() {
        return chain.size();
    }

    /**
     * @param extensionPoint 报给运维的<b>字段标识</b>——取的是 <b>SPI 方法名</b>（{@code resolveUserId}）
     *                       而<b>不是列名</b>（{@code user_id}）。理由有两条，且都是硬的：<br>
     *                       ① <b>它不可能与表列漂移</b>：方法名由 {@link HostContextResolver}
     *                       这个接口唯一定死；而列名常量的家在 {@code storage.AuditColumns}，
     *                       本包**够不到**（E5：{@code context} 零依赖，不得反向引用 {@code storage}）
     *                       ——在这里写列名就等于开出第二份平行的定义，列名一改而此处没跟，
     *                       报文就会指向一个**已经不存在的列**，且没有任何东西会报错；<br>
     *                       ② <b>它正是使用方要改的那个东西</b>：看到 {@code resolveUserId}
     *                       就知道去查自己覆写的方法，而列名还要在脑子里做一次映射。
     */
    private String first(AuditInvocation inv, String extensionPoint, String consequence, Step step) {
        for (HostContextResolver resolver : chain) {
            try {
                String value = step.apply(resolver, inv);
                if (value != null) {
                    return value;
                }
            } catch (RuntimeException | LinkageError e) {
                // 解析器异常按"取不到"处理，不得冒泡到业务（§10 主体判定测试）——**行为一字不变**。
                // 额外把这件事说给诊断出口：否则"解析器一直抛"与"没写解析器"在数据上完全一样。
                report(resolver, extensionPoint, consequence, e);
            }
        }
        return null;
    }

    /**
     * 把"某个解析器在求<b>哪个字段</b>时抛了异常"报给诊断出口；出口为空则静默。
     *
     * <p><b>报文必须点名是哪个扩展点</b>：三个字段的后果天差地别，而这条告警是运维区分
     * "批处理没有操作主体的正常状态"与"宿主的解析器坏了"的<b>唯一</b>手段——
     * 不点名，收到告警也不知道该不该紧急处理、该去改哪里。
     */
    private void report(HostContextResolver resolver, String extensionPoint, String consequence, Throwable cause) {
        if (diagnostic == null) {
            return;
        }
        String type = resolver.getClass().getName();
        try {
            diagnostic.accept(type,
                    "宿主上下文解析器执行失败，本次按「取不到」处理并继续下探（不影响业务）："
                            + "扩展点=" + extensionPoint + "，解析器=" + type + " -> " + cause
                            + "。后果：" + consequence + "。");
        } catch (RuntimeException | LinkageError ignored) {
            // 诊断出口自己出问题不得反过来影响取值——它本就是"尽力而为"的旁路，
            // 且这里若抛出，就把"解析器异常不冒泡到业务"这条硬要求绕过去了。
        }
    }

    private interface Step {
        String apply(HostContextResolver resolver, AuditInvocation inv);
    }
}
