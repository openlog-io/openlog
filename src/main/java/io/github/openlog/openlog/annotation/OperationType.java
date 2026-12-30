package io.github.openlog.openlog.annotation;

/**
 * 操作类型。<b>判定只看"这次调用对业务数据做了什么"</b>——不看入口形态、不看方法名、
 * 不看是人工还是系统发起。
 *
 * <p>判定顺序（逐问逐答；先答"改变了吗"能排掉一半歧义）：
 * <ol>
 *   <li>改变了业务数据吗？ 没有 → {@link #QUERY}</li>
 *   <li>改变了 —— 该对象是本次调用<b>新建</b>的吗？ 是 → {@link #ADD}；否 → {@link #UPDATE}</li>
 *   <li>{@link #DELETE} 只用于对象<b>真的被删除</b></li>
 * </ol>
 *
 * <p><b>撤销 / 冲正 / 反冲一律记 {@link #UPDATE}，不得记 {@code DELETE}</b>——那些操作改变的是
 * 交易<b>状态</b>，交易本身仍然存在；记成 {@code DELETE} 会让"这笔交易被删过"成为一条假事实。
 *
 * <p><b>为什么没有 EDIT</b>：早期版本用 {@code EDIT}/{@code UPDATE} 两值表示"修改"，但二者在中文里
 * 都译作"修改"，没有任何可操作的区分依据，标注的人只能随机选，这个维度从一开始就不可聚合。
 * 现按"<b>新增 vs 变更</b>"这个<b>可判定</b>的界重新划分。本期只这四个值，新增值必须先登记语义与判定规则。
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
public enum OperationType {
    ADD, UPDATE, DELETE, QUERY
}
