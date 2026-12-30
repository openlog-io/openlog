package io.github.openlog.openlog.context;

import java.util.Collections;
import java.util.List;

/**
 * 宿主对 openlog 的<b>唯一入口声明</b>。
 *
 * <p>使用方只需实现这一个 bean——所有需要设置的东西都在这一个文件里，读一遍即可回答
 * "这个宿主给 openlog 提供了什么"，不会出现"还有另一个接口忘了实现"。
 *
 * <p>外层按用途分三组：应用标识（必写）、结果判定（可选）、运行时解析（可选）。
 * 分组的依据是<b>"何时才能确定"</b>：前两组是启动时即确定的静态事实，第三组要调用现场
 * 才能取值——三种东西性质不同，所以<b>分组但不拍平</b>。
 * 注意第三组仍是<b>可插多个的解析链</b>，收口只改入口形态，不改链路语义。
 *
 * <p><b>实现代码里必须写全链</b>（{@code decl.identity().applicationName()}）。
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
public interface OpenLogHostDeclaration {

    /**
     * ① 应用标识。<b>必写</b>——不实现就编译不过
     * （编译期强制的"必须显式声明"，这是本组件"必须显式"最硬的保证）。
     */
    Identity identity();

    /**
     * ② 结果判定。<b>可选</b>——返回 {@code null} 即<b>未表态</b>，组件按规格 §6.4 的
     * 默认行为处理（{@code operation_result} 一律 {@code UNKNOWN}）并记启动 {@code WARN}。
     *
     * <p>若确认本宿主无需判定，应显式 {@code return ResultJudgement.NONE}
     * （弃权合法、不告警）——"未表态"与"明确弃权"必须可区分，否则批处理宿主会永远背
     * 一条消不掉的告警，而<b>告警一旦变成噪音就等同于静默</b>。
     */
    default ResultJudgement resultJudgement() {
        return null;
    }

    /**
     * ③ 运行时上下文解析链。<b>可选</b>——不覆写时组件只注册通用实现（如 Servlet 取 IP）。
     *
     * <p>返回的 {@code List} 是解析链的<b>第 1 级</b>，<b>顺序就是 List 顺序</b>
     * （这些是 {@code new} 出来的实例，不是容器 bean，因此 {@code @Order} 无处可标）；
     * 容器内独立注册的 {@code HostContextResolver} bean 是第 2 级、按 {@code @Order} 生效，
     * 整体排在本 List 之后；组件默认实现排链尾兜底（规格 §5 的"解析链的组成级联"）。
     */
    default List<HostContextResolver> contextResolvers() {
        return Collections.emptyList();
    }

    // ══════════════ 分组定义 ══════════════

    /** ① 应用标识：启动时即确定的宿主静态事实。 */
    interface Identity {

        /**
         * 审计列 {@code application_name} 的值（本条审计由哪个应用产生）。不得为空。
         *
         * <p><b>只来自这里</b>——组件不读 {@code spring.application.name}，也不读任何属性名：
         * 那是在假设"该属性的值就是审计列该承载的值"，宿主设成通用名或与审计口径不一致时
         * 会<b>静默写错模块标识</b>，而写错比写空更糟。
         */
        String applicationName();

        /** 审计写入的数据源：容器内一个 {@code DataSource} bean 的<b>名字</b>。不得为空。 */
        String datasourceBeanName();

        /** 链路号来源。<b>没有链路号概念的宿主显式返回 {@link TraceIdSource#NONE}</b>，不要返回 {@code null}。 */
        TraceIdSource traceId();
    }

    /**
     * ② 结果判定：<b>一组管一件事</b>——怎么判断业务正确、怎么获取失败信息（规格 §6.4）。
     * 组内提供<b>两种手段</b>：表达式（声明式，够用就别写代码）与 {@link #resolver()}（代码，复杂场景用）。
     */
    interface ResultJudgement {

        /**
         * <b>显式声明"本宿主不判定业务成败"</b>：{@code operation_result} 一律记 {@code UNKNOWN}，
         * 且<b>不告警</b>——这是合法状态，与 {@link TraceIdSource#NONE} 同构。
         *
         * <p>与"未表态"的区别是<b>刻意</b>的：不覆写 {@link OpenLogHostDeclaration#resultJudgement()}
         * （返回 {@code null}）属<b>漏配</b>，记 {@code WARN}；返回本常量属<b>明确表态</b>，记 {@code INFO}。
         */
        ResultJudgement NONE = new ResultJudgement() {
        };

        /**
         * 怎么判断业务正确：对方法返回值求值的 SpEL。{@code null} → 本方法不提供判据。
         *
         * <p><b>方法级</b> {@code @LogAudit#successExpression()} <b>优先于</b>本表达式
         * （规格 §6.4-2 第 3 级）——宿主级那条盖不住 {@code void} 方法与返回体形状不同的方法。
         */
        default String successExpression() {
            return null;
        }

        /**
         * 怎么获取失败信息：对方法返回值或 {@code #exception} 求值的 SpEL。
         * 同一表达式按路径分流——走异常路径写 {@code exception_summary}，走业务失败路径写
         * {@code failure_reason}。
         *
         * <p>{@code null} → 异常取 {@code ex.getMessage()}（为空退化 {@code toString()}）、
         * 业务失败时 {@code failure_reason} 留空。
         *
         * <p><b>声明了但求值落空 → 回落上述默认取值，不得静默写空</b>（否则"声明了它"会
         * 副作用式清空 {@code exception_summary}）。
         */
        default String failureInfoExpression() {
            return null;
        }

        /**
         * 复杂场景（MQ 消费 / 批处理 / 无 HTTP 响应体）<b>用代码判定</b>的 SPI。
         * 返回 {@code null} → 本宿主不使用 SPI。需要多套判定逻辑时，在实现内部自行分发。
         *
         * <p>优先级见规格 §6.4-2：<b>resolver 表态 &gt; successExpression &gt; UNKNOWN</b>。
         * 与 {@link #successExpression()} 同时给出时以本方法为准（代码判定的信息量更大）。
         */
        default OperationResultResolver resolver() {
            return null;
        }
    }
}
