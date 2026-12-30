package io.github.openlog.openlog.resolver;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.openlog.openlog.context.AuditInvocation;

/**
 * 把一次调用现场摊成 SpEL 变量表（规格 §6.6"求值上下文"）。
 *
 * <p><b>没有内置变量</b>：可用变量只有方法参数（{@code #参数名}）与返回值。
 *
 * <p><b>三张表，按用途分开</b>——范围给错会静默落空，所以刻意不提供"一张大表"：
 * <table border="1">
 *   <caption>变量可用范围</caption>
 *   <tr><th>方法</th><th>方法参数</th><th>{@code #return} / {@code #result}</th><th>{@code #exception}</th><th>用于</th></tr>
 *   <tr><td>{@link #inParams}</td><td>✓</td><td>—</td><td>—</td><td>{@code inputParams}</td></tr>
 *   <tr><td>{@link #outParams}</td><td>✓</td><td>✓</td><td>—</td><td>{@code outputParams}、业务主键</td></tr>
 *   <tr><td>{@link #forJudgement}</td><td>✓</td><td>✓</td><td>✓（值可为 {@code null}）</td><td>成败判据、失败信息表达式</td></tr>
 * </table>
 *
 * <p><b>{@code #return} 与 {@code #result} 是等价别名</b>：规格 §6.6 的取值表写 {@code #return}，
 * 而 §6.4-7 的判据变量写 {@code #result}——同一个值两个名字。既然两处都是规范，
 * 这里<b>同时绑定两个变量</b>，避免使用方按任一处写都落空（那会静默退化成 {@code UNKNOWN}）。
 *
 * <p><b>出参阶段保留方法参数</b>是刻意的：规格 §6.5-2 允许把<b>入参</b>当输出记录
 * （{@code outputParams = {"#b"}}，用于 {@code void} 方法）。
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
public final class InvocationVariables {

    /** 方法返回值变量名（规格 §6.6 的取值表达式用它）。 */
    public static final String RETURN = "return";

    /** 方法返回值变量名的等价别名（规格 §6.4-7 的判据表达式用它）。 */
    public static final String RESULT_ALIAS = "result";

    /** 异常对象变量名，仅异常路径有实义（其它路径绑定为 {@code null}）。 */
    public static final String EXCEPTION = "exception";

    private InvocationVariables() {
    }

    /** 入参阶段：只有方法参数。 */
    public static Map<String, Object> inParams(AuditInvocation inv) {
        return bindParams(inv);
    }

    /** 出参阶段：方法参数 + 返回值。 */
    public static Map<String, Object> outParams(AuditInvocation inv, Object result) {
        Map<String, Object> vars = bindParams(inv);
        bindReturn(vars, result);
        return vars;
    }

    /** 判据：方法参数 + 返回值（两个别名）+ 异常对象（非异常路径绑定为 {@code null}）。 */
    public static Map<String, Object> forJudgement(AuditInvocation inv, Object result, Throwable thrown) {
        Map<String, Object> vars = bindParams(inv);
        bindReturn(vars, result);
        vars.put(EXCEPTION, thrown);
        return vars;
    }

    /**
     * 方法参数名是否可用——即被拦截方法所在工程是否开启了 {@code -parameters}
     * （规格 §6.6 硬要求、§7 处理表）。
     *
     * <p>任一参数 {@code isNamePresent()} 为假，就说明编译时没保留参数名：此时所有
     * {@code #参数名} 表达式都会静默落空，组件必须告警。
     */
    public static boolean hasUsableParameterNames(Method method) {
        Parameter[] parameters = method.getParameters();
        if (parameters.length == 0) {
            return true;
        }
        for (Parameter parameter : parameters) {
            if (!parameter.isNamePresent()) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Object> bindParams(AuditInvocation inv) {
        Map<String, Object> vars = new LinkedHashMap<>();
        Parameter[] parameters = inv.method().getParameters();
        Object[] args = inv.args();
        for (int i = 0; i < parameters.length; i++) {
            vars.put(parameters[i].getName(), args != null && i < args.length ? args[i] : null);
        }
        return vars;
    }

    private static void bindReturn(Map<String, Object> vars, Object result) {
        vars.put(RETURN, result);
        vars.put(RESULT_ALIAS, result);
    }
}
