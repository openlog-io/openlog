package io.github.openlog.openlog.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 技术操作日志注解。
 * 标注在需要记录技术操作日志的方法上，方法执行结束后生成一条审计记录。
 *
 * <p><b>使用约束</b>（规格 §4.4）：只允许标注<b>方法</b>（不支持类级）；不是
 * {@code @Repeatable}，同一方法标注两次是编译错误，一次方法执行只产生一条日志；
 * 被标注方法还须是 <b>Spring 容器管理的 bean 的方法</b>才会被切面拦截
 * （不在容器内的入口——host SPI 消息消费者、监听器、{@code new} 出来的对象——
 * 标了也不记录，且不报错）。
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
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface LogAudit {

    /** 操作类型，必填。写入 operation_type。判定规则见 {@link OperationType}。 */
    OperationType operationType();

    /** 业务类型字符串，必填。使用方按业务场景定义稳定的业务类型值，写入 business_type。 */
    String businessType();

    /** 业务描述，必填。如"交易修改"。写入 business_description。 */
    String description();

    /** 业务主键的<b>名称</b>，可选。使用方自填（如"交易号""审批单号"），用于人读；不填时字段为空。写入 business_key_name。 */
    String businessKeyName() default "";

    /** 业务主键提取配置，可选。 */
    BusinessKey businessKey() default @BusinessKey;

    /** 入参提取配置，可选。为空表示不记录入参。写入 input_param。 */
    String[] inputParams() default {};

    /** 出参提取配置，可选。为空表示不记录出参。写入 output_param。取值规则见规格 §6.5。 */
    String[] outputParams() default {};

    /**
     * 入参中要<b>脱敏</b>的字段名，可选。命中者一律写 {@code ******}。规则见规格 §6.5。
     *
     * <p><b>这里给的是字段名，不是 SpEL 表达式</b>——写 {@code "password"}，<b>不要</b>写
     * {@code "#request.input['password']"}。属性名特意带 {@code Fields} 后缀，就是为了让这一
     * 差别在名字上就看得见：写错形态不会报错、只会静默不打码。
     *
     * <p>匹配是<b>精确键名 + 忽略大小写</b>：{@code "id"} 不会命中 {@code idCard}；
     * {@code "password"} 命中 {@code password} / {@code Password}。作用于嵌套对象与数组元素里的
     * 同名字段。值为空（取不到）时不替换——脱敏不改变"取不到"这一事实。
     */
    String[] maskInputFields() default {};

    /**
     * 出参中要<b>脱敏</b>的字段名，可选。规则同 {@link #maskInputFields()}。
     *
     * <p>与入参分开声明而不共用一个名单：入参与出参的敏感面常常不同（入参有密码、出参没有；
     * 出参有完整证件号、入参只有后四位），合并会让"只想脱一边"的人被迫两边都脱。
     */
    String[] maskOutputFields() default {};

    /**
     * <b>方法级</b>成败判据，可选。一条 SpEL，对方法返回值求值。
     * 为空 → 用宿主声明里的 {@code resultJudgement().successExpression()}。
     *
     * <p><b>为什么需要方法级</b>：宿主声明里的那条表达式是<b>宿主级</b>的，而返回体形状是
     * <b>方法级</b>的——同一个宿主里，返回 {@code Map}（含 {@code sys}）的方法、
     * 返回业务 VO 的方法、以及 {@code void} 方法同时存在。一条宿主级表达式盖不住后两者
     * （{@code #result} 为 {@code null} ⇒ 必然落空 ⇒ 静默退化为 {@code UNKNOWN}）。
     * 这也是注解里其它项（{@code inputParams}/{@code outputParams}/{@code businessKey}）
     * 本来就都是方法级的。
     */
    String successExpression() default "";
}
