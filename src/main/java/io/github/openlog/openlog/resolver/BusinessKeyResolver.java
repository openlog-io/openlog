package io.github.openlog.openlog.resolver;

import java.util.Map;

import io.github.openlog.openlog.annotation.BusinessKey;
import io.github.openlog.openlog.annotation.KeySource;
import io.github.openlog.openlog.annotation.LogAudit;

/**
 * 业务主键解析（规格 §6.3）。
 *
 * <p><b>两个扫描阶段</b>，由 {@link KeySource} 决定走哪几个：
 * <table border="1">
 *   <caption>扫描阶段</caption>
 *   <tr><th>source</th><th>阶段 1（入参）</th><th>阶段 2（出参）</th></tr>
 *   <tr><td>{@code IN_PARAM}</td><td>走</td><td>不走</td></tr>
 *   <tr><td>{@code OUT_PARAM}</td><td>不走</td><td>走</td></tr>
 *   <tr><td>{@code IN_PARAM_THEN_OUT_PARAM}（默认）</td><td>走</td><td>阶段 1 未命中才走</td></tr>
 * </table>
 *
 * <p><b>两个阶段的变量表不同</b>：入参阶段只有方法参数；出参阶段是<b>方法参数 + {@code #return}</b>
 * ——后者是刻意的，因为规格 §6.5-2 允许把<b>入参</b>当输出记录
 * （{@code outputParams = {"#b"}}，用于 {@code void} 方法），所以出参阶段必须仍能取到参数。
 *
 * <p>{@code business_key_source} 记的是<b>在哪个阶段命中</b>，不是"值来自参数还是返回值"：
 * {@code #b} 在出参阶段命中就记 {@code OUT_PARAM}。
 *
 * <p>命中即止；未命中时三列（{@code business_key} / {@code business_key_path} /
 * {@code business_key_source}）<b>一起落空</b>，且<b>不记录失败原因</b>；单条表达式求值异常
 * 按落空处理并继续尝试下一条。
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
public final class BusinessKeyResolver {

    private final SpelEvaluator spel;

    public BusinessKeyResolver(SpelEvaluator spel) {
        this.spel = spel;
    }

    /**
     * @param inVars  入参阶段变量表：方法参数名 → 实参
     * @param outVars 出参阶段变量表：方法参数名 → 实参，外加 {@code return} → 方法返回值
     * @return 命中结果；未命中（含未配置 {@code paths}）返回 {@code null}
     */
    public ResolvedBusinessKey resolve(LogAudit annotation, Map<String, Object> inVars, Map<String, Object> outVars) {
        BusinessKey businessKey = annotation.businessKey();
        String[] paths = businessKey.paths();
        if (paths == null || paths.length == 0) {
            return null;
        }
        KeySource source = businessKey.source();
        if (source == KeySource.IN_PARAM || source == KeySource.IN_PARAM_THEN_OUT_PARAM) {
            ResolvedBusinessKey hit = scan(paths, inVars, ResolvedBusinessKey.IN_PARAM);
            if (hit != null) {
                return hit;
            }
        }
        if (source == KeySource.OUT_PARAM || source == KeySource.IN_PARAM_THEN_OUT_PARAM) {
            return scan(paths, outVars, ResolvedBusinessKey.OUT_PARAM);
        }
        return null;
    }

    private ResolvedBusinessKey scan(String[] paths, Map<String, Object> vars, String source) {
        for (String path : paths) {
            Object value = spel.eval(path, vars);
            if (value != null) {
                return new ResolvedBusinessKey(String.valueOf(value), path, source);
            }
        }
        return null;
    }
}
