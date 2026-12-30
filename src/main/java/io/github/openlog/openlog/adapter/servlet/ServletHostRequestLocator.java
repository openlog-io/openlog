package io.github.openlog.openlog.adapter.servlet;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.HostRequestLocator;

/**
 * 组件提供的默认 {@link HostRequestLocator}：从 Web 请求里找出 {@code HttpServletRequest}。
 *
 * <p><b>两处来源，按可靠性排序</b>：
 * <ol>
 *   <li><b>方法实参</b>——最可靠。Spring host 侧控制器签名常带 {@code HttpServletRequest}
 *       （实测 {@code (OnlineRequest, HttpServletRequest, HttpServletResponse)}）；</li>
 *   <li><b>{@code RequestContextHolder}</b>——兜底。仅当实参里没有时才用，且它<b>只在
 *       业务线程内有效</b>（异步线程里已被清空）——组件对它的调用点固定在组装快照那一步，
 *       这正是规格 §6.7 要求的时序。</li>
 * </ol>
 *
 * <p><b>排链尾</b>：{@code @Order(LOWEST_PRECEDENCE)}。使用方若注册了自己的定位器
 * （例如把批处理作业上下文伪装成"宿主请求"），由它们优先表态。
 *
 * <p><b>注册条件</b>：由自动配置以 {@code @ConditionalOnClass(HttpServletRequest)} 注册
 * ——非 Web 宿主（纯批处理）不注册，{@code hostRequest()} 恒为 {@code null}，
 * 与"批处理 / 消息调用"的判据一致。
 *
 * <p>这是本组件<b>允许使用 Web 类型</b>的两个类之一（另一个是 {@code ServletClientIpResolver}），
 * 与规格 E4 及 §2 依赖表的归属一致。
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
@Order(Ordered.LOWEST_PRECEDENCE)
public class ServletHostRequestLocator implements HostRequestLocator {

    @Override
    public Object locate(AuditInvocation inv) {
        HttpServletRequest fromArgs = fromArguments(inv);
        return fromArgs != null ? fromArgs : fromRequestContextHolder();
    }

    /** ① 方法实参里的 {@code HttpServletRequest}。 */
    private static HttpServletRequest fromArguments(AuditInvocation inv) {
        Object[] args = inv.args();
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg instanceof HttpServletRequest request) {
                return request;
            }
        }
        return null;
    }

    /**
     * ② {@code RequestContextHolder} 兜底。
     *
     * <p>不在 Web 请求线程里（批处理、消息消费、异步线程）时返回 {@code null}——
     * 那是宿主自己判断"HTTP 调用 vs 其它调用"的正常输入，不是错误。
     */
    private static HttpServletRequest fromRequestContextHolder() {
        try {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
                return attributes.getRequest();
            }
            return null;
        } catch (RuntimeException | LinkageError e) {
            // 不在请求线程、或 spring-web 在运行期缺失（理论上已被 @ConditionalOnClass 挡住）。
            return null;
        }
    }
}
