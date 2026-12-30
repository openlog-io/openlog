package io.github.openlog.openlog.context;

/**
 * 运行时上下文解析扩展点：逐字段表态，返回 {@code null} 表示"我不表态"。
 *
 * <p>三个方法都是 {@code default}，<b>使用方只覆写自己关心的那一个</b>——这是"改一个字段不会碰掉
 * 其它字段"的关键（规格 §5）。
 *
 * <p><b>应用名不在这里</b>：{@code applicationName} 是启动时即确定的静态事实，只由
 * {@link OpenLogHostDeclaration} 提供，不给运行时覆写入口——避免同一个字段出现两个来源。
 *
 * <p><b>{@code userId} 没有默认实现</b>：组件对"用户是谁"保持无知（不内置 JWT 解码、
 * 不认任何固定头名）。链上无人提供时 {@code user_id} 为空、{@code user_type = SYSTEM}。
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
public interface HostContextResolver {

    /**
     * 用户标识原始值。取不到返回 {@code null}。
     *
     * <p><b>只返回原始值</b>：{@code user_type = userId 非空 ? HUMAN : SYSTEM} 的判定
     * <b>永远留在核心</b>（不下放）。否则批处理极易顺手把操作系统账号填进来，
     * {@code user_type} 就会从 {@code SYSTEM} 翻成 {@code HUMAN}，让系统操作冒充人工操作。
     *
     * <p><b>安全加固</b>：本方法抛出的异常会被组件捕获并按"取不到"处理，
     * 不得冒泡到业务线程。
     */
    default String resolveUserId(AuditInvocation inv) {
        return null;
    }

    /**
     * 操作发起地址。取不到返回 {@code null}。
     *
     * <p>语义是"<b>操作发起地址</b>"而非"客户端地址"：在线接口写客户端 IP，
     * 批处理写执行主机 IP，无来源时为空。
     */
    default String resolveClientIp(AuditInvocation inv) {
        return null;
    }

    /**
     * 链路号覆写：<b>优先于</b>声明里的表达式。
     *
     * <p>MDC / ThreadLocal / HTTP 请求头 / 消息头等来源走这里——声明里的表达式只对方法参数求值，
     * 够不到这些地方。取不到返回 {@code null}，由声明里的表达式或
     * {@link TraceIdSource#NONE} 继续兜底。
     *
     * <p><b>时序</b>：本方法在<b>业务线程内、提交异步任务之前</b>被调用（组装快照那一步），
     * 因此 {@code RequestContextHolder} 与请求头此时仍然可用。
     */
    default String resolveTraceId(AuditInvocation inv) {
        return null;
    }
}
