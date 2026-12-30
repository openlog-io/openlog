package io.github.openlog.openlog.autoconfigure;

import io.github.openlog.openlog.context.OpenLogHostDeclaration;

/**
 * 从宿主声明里<b>校验并提取</b>出来的四项（规格 §7 的处理表逐行校验后的产物）。
 *
 * <p><b>与声明分开的原因</b>：声明是使用方给的原值，其中可能有空白、未表态、写错的表达式；
 * 校验后要用的值（应用名、链路号表达式、判定组、数据源名）必须是"已经处理过的"——空白一律
 * 归一为 {@code null}（落空），预编译失败的表达式按"未表态"处理。装配的其余部分只消费本对象，
 * 不再重复判断，**也不再自己去读 {@code declaration.identity()}**。
 *
 * <p><b>{@code datasourceBeanName} 为什么也在这里</b>（V3.32，review 反馈修正）：它原先由装配层
 * 现读现判，于是"宿主 {@code identity()} 为 null"这件事被<b>两处各报一次</b>——声明校验报一次、
 * 装配层再报一次，而两个 bean 之间<b>没有依赖边</b>（装配层不消费本对象），谁也拦不住谁。
 * 收进本对象后：判空只可能发生一次，装配层拿到的是已归一的值，**重复告警结构上不可能**。
 *
 * @param applicationName    审计列 {@code application_name} 的值；未声明或空白为 {@code null}
 * @param datasourceBeanName 审计写入的数据源 bean 名；**未声明或空白为 {@code null}**。
 *                           注意 {@code write-mode=file} 时本项恒为 {@code null} 且<b>不告警</b>
 *                           ——该模式不解析数据源，"没声明"是配置预期而非漏配（规格 B7.3）
 * @param traceIdExpression  声明里的链路号 SpEL；{@code NONE} / 未表态 / 空白 / 预编译失败均为 {@code null}
 * @param resultJudgement    校验后的判定组；未声明为 {@code null}（＝未表态）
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
public record DeclarationInfo(
        String applicationName,
        String datasourceBeanName,
        String traceIdExpression,
        OpenLogHostDeclaration.ResultJudgement resultJudgement) {

    /** 声明 bean 缺失（或 {@code identity()} 为 null）时的降级取值：四项全空（已有一条汇总 {@code WARN} 说明后果）。 */
    public static DeclarationInfo degraded() {
        return new DeclarationInfo(null, null, null, null);
    }
}
