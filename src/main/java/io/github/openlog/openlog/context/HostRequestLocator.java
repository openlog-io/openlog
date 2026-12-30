package io.github.openlog.openlog.context;

/**
 * 找出"宿主请求对象"的扩展点（规格 §5）。
 *
 * <p><b>为什么需要它</b>：{@link AuditInvocation#hostRequest()} 要返回 Web 宿主的
 * {@code HttpServletRequest}，而 {@code AuditInvocation} 由 {@code openlog.interceptor}
 * 构造——拦截器<b>不得 import 任何 Web 类型</b>（宿主差异只能出现在 {@code adapter.default}，
 * 且依赖表把 {@code spring-web}/{@code jakarta.servlet-api} 的归属写在那里）。
 * 因此"把请求对象找出来"必须由适配层提供，核心只认这个返回 {@code Object} 的扩展点。
 *
 * <p><b>不告警</b>：与"缺 {@code userId} 解析器"不同，<b>没有宿主请求对象不是漏配</b>
 * ——纯批处理宿主本就如此，因此不产生任何启动告警。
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
public interface HostRequestLocator {

    /**
     * @return 宿主请求对象；返回 {@code null} 表示<b>我不表态</b>，交给链上下一个实现。
     *         Web 宿主返回 {@code HttpServletRequest}，无 HTTP 时最终为 {@code null}。
     */
    Object locate(AuditInvocation inv);
}
