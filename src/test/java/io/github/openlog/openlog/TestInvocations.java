package io.github.openlog.openlog;

import java.lang.reflect.Method;

import io.github.openlog.openlog.context.AuditInvocation;

/**
 * 测试用的 {@link AuditInvocation} 替身（仅测试源码，不属于交付物）。
 *
 * <p>把"方法 + 实参 + 宿主请求对象"三件事拼成一个调用现场。刻意不做成 mock：
 * {@code AuditInvocation} 是组件自己的契约接口，用真实实现能让测试跑在真实语义上
 * （例如 {@code argAt} 的越界与类型不符返回 {@code null}）。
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
public final class TestInvocations {

    private TestInvocations() {
    }

    /** 无 HTTP 上下文（纯批处理 / 消息场景）。 */
    public static AuditInvocation of(Method method, Object... args) {
        return withHostRequest(method, null, args);
    }

    /**
     * 指定宿主请求对象（Web 宿主场景）。
     *
     * <p>刻意不重载成 {@code of(Method, Object, Object...)}——那会与 {@code of(Method, Object...)}
     * 在"两个实参且第二个是 Object"时产生歧义，编译器直接报"两个方法都匹配"。
     */
    public static AuditInvocation withHostRequest(Method method, Object hostRequest, Object... args) {
        return new AuditInvocation() {
            @Override
            public Method method() {
                return method;
            }

            @Override
            public Object[] args() {
                return args == null ? new Object[0] : args;
            }

            @Override
            public Object target() {
                return null;
            }

            @Override
            public Object hostRequest() {
                return hostRequest;
            }

            @Override
            @SuppressWarnings("unchecked")
            public <T> T argAt(int index, Class<T> type) {
                Object[] values = args();
                if (type == null || index < 0 || index >= values.length) {
                    return null;
                }
                Object value = values[index];
                return type.isInstance(value) ? (T) value : null;
            }
        };
    }

    /** 按名字取方法，便于声明式的测试夹具。 */
    public static Method method(Class<?> owner, String name, Class<?>... parameterTypes) {
        try {
            return owner.getDeclaredMethod(name, parameterTypes);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("测试夹具方法不存在：" + owner.getName() + "#" + name, e);
        }
    }
}
