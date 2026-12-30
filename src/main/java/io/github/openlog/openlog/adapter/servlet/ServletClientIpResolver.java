package io.github.openlog.openlog.adapter.servlet;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.HostContextResolver;

/**
 * 组件的默认 {@code clientIp} 解析器：Servlet 请求头的<b>逐级回退链</b>（规格 §6.3）。
 *
 * <p>回退顺序<b>写死</b>（与规格一致，逐级回退、命中即止）：
 * <pre>
 * X-Forwarded-For → Proxy-Client-IP → WL-Proxy-Client-IP
 *   → HTTP_CLIENT_IP → HTTP_X_FORWARDED_FOR → RemoteAddr
 * </pre>
 *
 * <p><b>只覆写 {@code resolveClientIp}</b>：{@code userId} 与 {@code traceId} 不表态
 * （{@code userId} 本就没有默认实现——组件对"用户是谁"保持无知）。这正是"逐字段覆写"的收益：
 * 使用方只换一个字段的来源时，其余字段不受影响。
 *
 * <p><b>排链尾</b>：{@code @Order(LOWEST_PRECEDENCE)}。使用方注册自己的解析器即可优先表态。
 *
 * <p><b>多级代理只落首个 IP</b>：{@code X-Forwarded-For} 可能是 {@code client, proxy1, proxy2}，
 * 按 §6.3 的口径取<b>第一个</b>（最靠近客户端的那个）。
 *
 * <p>这是本组件<b>允许使用 Web 类型</b>的两个类之一（另一个是 {@link ServletHostRequestLocator}），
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
public class ServletClientIpResolver implements HostContextResolver {

    /** 回退链，顺序即优先级（规格 §6.3 写死）。 */
    private static final String[] HEADER_CHAIN = {
            "X-Forwarded-For",
            "Proxy-Client-IP",
            "WL-Proxy-Client-IP",
            "HTTP_CLIENT_IP",
            "HTTP_X_FORWARDED_FOR",
    };

    @Override
    public String resolveClientIp(AuditInvocation inv) {
        HttpServletRequest request = servletRequest(inv);
        if (request == null) {
            // 无 HTTP 上下文（批处理 / 消息 / 异步线程）→ 不表态，交回链上其它解析器。
            return null;
        }
        for (String header : HEADER_CHAIN) {
            String value = firstIp(request.getHeader(header));
            if (value != null) {
                return value;
            }
        }
        return blankToNull(request.getRemoteAddr());
    }

    /**
     * 请求对象统一从 {@link AuditInvocation#hostRequest()} 取——那里已经走
     * {@link ServletHostRequestLocator} 的定位链（方法实参优先、再回退 {@code RequestContextHolder}），
     * 不在这里重复一遍定位逻辑。
     */
    private static HttpServletRequest servletRequest(AuditInvocation inv) {
        return inv.hostRequest() instanceof HttpServletRequest request ? request : null;
    }

    /** 取首段（多级代理只落首个 IP），并跳过空白值。 */
    private static String firstIp(String rawHeader) {
        if (rawHeader == null) {
            return null;
        }
        int comma = rawHeader.indexOf(',');
        String value = (comma >= 0 ? rawHeader.substring(0, comma) : rawHeader).trim();
        return value.isEmpty() ? null : value;
    }

    private static String blankToNull(String value) {
        return (value == null || value.trim().isEmpty()) ? null : value;
    }
}
