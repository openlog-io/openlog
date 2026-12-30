package io.github.openlog.openlog.storage;

import io.github.openlog.openlog.context.AuditContext;

/**
 * 审计记录的提交入口（规格 §8.1）。
 *
 * <p><b>契约要点</b>：
 * <ul>
 *   <li><b>异步</b>：不加入业务事务——业务事务回滚，技术日志仍应保留；</li>
 *   <li><b>不阻断业务</b>：任何失败都不得向调用线程抛出；队列满时该条记录直接写 fallback 文件，
 *       <b>不转同步、不阻塞业务线程</b>；</li>
 *   <li><b>不重试、不回推</b>：写库失败（连接失效等）记诊断日志并降级为写 fallback 文件。</li>
 * </ul>
 *
 * <p>实现方需要自己保证"绝不抛出"——调用点在工作流监听器 / 消息消费者内部时，
 * 抛异常会连带影响业务动作。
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
public interface AuditRepository {

    /**
     * 提交一条审计记录。实现必须<b>吞掉所有异常</b>并尽快返回。
     *
     * @param context 在<b>调用线程内</b>已组装完毕的完整快照（规格 §6.7）——实现方
     *                <b>不得</b>在异步线程内回调宿主、读 ThreadLocal 或请求对象
     */
    void submit(AuditContext context);
}
