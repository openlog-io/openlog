package io.github.openlog.openlog.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * 业务主键提取配置。
 *
 * <p>本注解用作 {@link LogAudit#businessKey()} 的成员类型，必须保留到运行期：
 * 若按默认的 CLASS 保留级别，切面读取 {@code logAudit.businessKey().paths()} 时会抛
 * {@code IncompleteAnnotationException}，且只在运行期暴露。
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
@Retention(RetentionPolicy.RUNTIME)
public @interface BusinessKey {

    /**
     * 主键取值路径，按数组顺序依次尝试，命中即止。
     *
     * <p>每个元素是一条 <b>SpEL 表达式</b>，可用变量只有方法参数（{@code #tradeId}、
     * {@code #a.auditId}、{@code #request.input['tradeId']}、{@code #items[0].id}）
     * 与返回值（{@code #return}、{@code #return.data.tradeId}）。
     * <b>没有内置变量</b>；只能用属性 + 索引写法，不能用方法调用写法；
     * 求值落空按落空处理，不报错、不阻断业务（规格 §6.6）。
     */
    String[] paths() default {};

    /** 取值来源，默认入参优先、出参兜底。 */
    KeySource source() default KeySource.IN_PARAM_THEN_OUT_PARAM;
}
