package io.github.openlog.openlog.resolver;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;

/**
 * SpEL 求值器：<b>只读上下文 + 表达式缓存 + 落空语义</b>（规格 §6.6）。
 *
 * <p><b>本类纯内部</b>，不属于对外契约面（对外 SPI 全部收在 {@code openlog.context}）。
 *
 * <p>三条硬要求：
 * <ol>
 *   <li><b>只用 {@code SimpleEvaluationContext}</b>（{@code forReadOnlyDataBinding()}），
 *       <b>不得用 {@code StandardEvaluationContext}</b>——后者支持 {@code T(...)} 类型引用、
 *       构造器调用与任意方法调用，等价于开放任意代码执行入口；前者只允许属性与索引读取，
 *       对"取值"场景完全够用。副作用之一：<b>不能写方法调用写法</b>
 *       （{@code #request.getInput()['k']}），只能用属性 + 索引（{@code #request.input['k']}）。</li>
 *   <li><b>必须缓存 {@code Expression}</b>：解析表达式有开销，而求值发生在业务线程（切面内），
 *       不缓存会直接拖慢业务。</li>
 *   <li><b>求值异常一律按"落空"处理</b>：单条表达式抛异常不中断其余尝试、不阻断业务
 *       （规格 §6.6-4、§6.5-5）。</li>
 * </ol>
 *
 * <p><b>线程安全</b>：缓存是 {@link ConcurrentHashMap}；求值上下文<b>每次新建</b>——
 * 变量（方法实参、返回值）逐次不同，共用一个上下文并 {@code setVariable} 会把变量变成跨线程的
 * 可变共享状态。{@code Expression} 本身线程安全，可安全复用。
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
public final class SpelEvaluator {

    private static final SpelEvaluator INSTANCE = new SpelEvaluator();

    private final ExpressionParser parser = new SpelExpressionParser();

    private final ConcurrentHashMap<String, Expression> cache = new ConcurrentHashMap<>();

    /** 无状态，单例即可。 */
    public static SpelEvaluator instance() {
        return INSTANCE;
    }

    /**
     * 解析并缓存表达式；解析失败抛 Spring 的 {@code ParseException}。
     *
     * <p>供<b>启动时预编译校验</b>使用（规格 §7：解析不过则启动 {@code WARN} 并按"未表态"
     * 处理，不让它等到第一次请求才静默落空）。
     */
    public Expression compile(String expression) {
        Expression cached = cache.get(expression);
        if (cached != null) {
            return cached;
        }
        Expression parsed = parser.parseExpression(expression);
        Expression existing = cache.putIfAbsent(expression, parsed);
        return existing != null ? existing : parsed;
    }

    /**
     * 求值；<b>落空返回 {@code null}</b>。
     *
     * <p>"落空"包含三种情形，对调用方是同一件事：表达式为空白、求值结果本身为 {@code null}、
     * 求值抛异常（含变量不存在、方法调用写法被拒、类型不符等）。三种都按规格的"未命中"处理。
     *
     * @param variables 变量表，键为<b>不带 {@code #} 的参数名</b>（另有 {@code return}、
     *                  {@code exception} 两个保留名）
     */
    public Object eval(String expression, Map<String, Object> variables) {
        if (expression == null || expression.trim().isEmpty()) {
            return null;
        }
        try {
            return compile(expression).getValue(context(variables));
        } catch (RuntimeException e) {
            // 规格 §6.6-4：单条表达式求值抛异常按落空处理，不中断其余 paths 的尝试、不阻断业务。
            // 刻意不记日志——规格明确"未命中不报错、不记录失败原因"（§6.3、§6.5-5）。
            return null;
        }
    }

    /**
     * 求值为布尔；<b>落空或结果不是布尔都返回 {@code null}</b>。
     *
     * <p>判据表达式需要区分"求值为 false"与"落空"（前者记 {@code FAILURE}、后者记
     * {@code UNKNOWN}，规格 §6.4-2 第 3 级），因此不能退化成 {@code boolean}。
     */
    public Boolean evalBoolean(String expression, Map<String, Object> variables) {
        Object value = eval(expression, variables);
        return value instanceof Boolean b ? b : null;
    }

    private SimpleEvaluationContext context(Map<String, Object> variables) {
        SimpleEvaluationContext context = SimpleEvaluationContext.forReadOnlyDataBinding().build();
        if (variables != null) {
            variables.forEach(context::setVariable);
        }
        return context;
    }
}
