package io.github.openlog.openlog.context;

import java.lang.reflect.Method;

/**
 * 一次被审计调用的现场。
 *
 * <p><b>宿主无关</b>：本接口<b>不出现任何 Web 类型</b>（{@code jakarta.servlet.*}、
 * {@code org.springframework.web.*}），{@link #hostRequest()} 返回 {@code Object}。
 *
 * <p><b>为什么入参不能用 {@code HttpServletRequest}</b>：{@code jakarta.servlet-api} 在本工程标了
 * {@code <optional>}，<b>不向消费者传递</b>。若接口签名里出现 {@code HttpServletRequest}，
 * 一个纯批处理应用<b>连实现这个接口都编译不过</b>——它 classpath 上根本没有该类型。
 * "批处理取本机 IP"这个需求会在<b>编译期</b>就被否掉，而不是运行期降级。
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
public interface AuditInvocation {

    /** 方法元数据（注解、参数名、返回类型）。 */
    Method method();

    /** 实参。 */
    Object[] args();

    /** 目标对象。 */
    Object target();

    /**
     * 宿主请求对象：Web 宿主是 {@code HttpServletRequest}，无 HTTP 时为 {@code null}。
     *
     * <p>这是宿主自己判断"HTTP 调用 vs 批处理 / 消息调用"的判据（规格 §5）——
     * 组件不替宿主判断。
     */
    Object hostRequest();

    /** 按下标取实参并收窄类型；下标越界或类型不符时返回 {@code null}（不抛异常）。 */
    <T> T argAt(int index, Class<T> type);
}
