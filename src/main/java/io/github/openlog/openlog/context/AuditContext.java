package io.github.openlog.openlog.context;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 一次审计调用的<b>完整快照</b>：在<b>调用线程内</b>组装完毕、随异步任务一并交付
 * （规格 §6.7 的固定组装顺序）。
 *
 * <p><b>不可变</b>：一经 {@link Builder#build()} 便不再变化，因此跨线程交给异步写入时
 * 不需要额外同步。异步线程内<b>不得</b>再访问 {@code RequestContextHolder}、
 * {@code HttpServletRequest} 或任何 ThreadLocal——凡需要这些才能取到的值，都已在
 * 调用线程内落进本对象。
 *
 * <p><b>两个 Object 字段是刻意的</b>：{@code inputParam} / {@code outputParam} 承载的是
 * <b>提取结果</b>，可能是三种形态之一——{@code null}（未配置或落空）、{@link String}
 * （单路径标量，直接落库）、{@link java.util.Map}（多路径或对象，键为表达式原文，
 * 待序列化）。规格 §6.7 规定"异步线程只做<b>序列化</b> + 写库 / 写文件"，因此
 * <b>提取在调用线程、序列化在异步线程</b>：提取可能要读请求对象，而请求对象在异步线程里
 * 可能已被回收。
 *
 * <p>本类只依赖 JDK（{@code openlog.context} 不声明任何第三方依赖，E5）。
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
public final class AuditContext {

    /** {@code user_type} 取值：有人工主体。 */
    public static final String USER_TYPE_HUMAN = "HUMAN";

    /**
     * {@code user_type} 取值：无人工主体（批处理、消息，以及<b>未取到标识且非天然人工动作</b>的场景）。
     *
     * <p>注意末句的限定：登录 / 登出（{@code businessType} 为 {@code LOGIN} / {@code LOGOUT}）
     * 即使未取到 {@code userId} 也记 {@code HUMAN}——故"<b>user_id 为空 + user_type = HUMAN</b>"
     * 是一个<b>合法形态</b>，不是数据错误（规格 §6.3）。
     */
    public static final String USER_TYPE_SYSTEM = "SYSTEM";

    private final String id;
    private final String businessType;
    private final String businessKeyName;
    private final String businessKey;
    private final String businessKeySource;
    private final String businessKeyPath;
    private final String operationType;
    private final String operationResult;
    private final String userId;
    private final String userType;
    private final String clientIp;
    private final String traceId;
    private final String applicationName;
    private final String businessDescription;
    private final String className;
    private final String methodName;
    private final Object inputParam;
    private final Object outputParam;
    /**
     * 入参 / 出参的脱敏<b>字段名</b>名单（规格 §6.5）。<b>名单本身必须随快照走</b>：
     * 序列化发生在异步线程，那里已经拿不到注解了。存放的是"规则"而不是"值"——
     * 真正敏感的值在树级脱敏之后才落进 {@code inputParam} / {@code outputParam}。
     */
    private final List<String> inputMaskFields;
    private final List<String> outputMaskFields;
    private final String exceptionType;
    private final String exceptionSummary;
    private final String failureReason;
    private final LocalDateTime operationTime;
    private final String systemTimezone;
    private final LocalDateTime createdTime;
    private final LocalDateTime lastUpdateTime;

    private AuditContext(Builder b) {
        this.id = b.id;
        this.businessType = b.businessType;
        this.businessKeyName = b.businessKeyName;
        this.businessKey = b.businessKey;
        this.businessKeySource = b.businessKeySource;
        this.businessKeyPath = b.businessKeyPath;
        this.operationType = b.operationType;
        this.operationResult = b.operationResult;
        this.userId = b.userId;
        this.userType = b.userType;
        this.clientIp = b.clientIp;
        this.traceId = b.traceId;
        this.applicationName = b.applicationName;
        this.businessDescription = b.businessDescription;
        this.className = b.className;
        this.methodName = b.methodName;
        this.inputParam = b.inputParam;
        this.outputParam = b.outputParam;
        this.inputMaskFields = b.inputMaskFields == null
                ? Collections.emptyList() : b.inputMaskFields;
        this.outputMaskFields = b.outputMaskFields == null
                ? Collections.emptyList() : b.outputMaskFields;
        this.exceptionType = b.exceptionType;
        this.exceptionSummary = b.exceptionSummary;
        this.failureReason = b.failureReason;
        this.operationTime = b.operationTime;
        this.systemTimezone = b.systemTimezone;
        this.createdTime = b.createdTime;
        this.lastUpdateTime = b.lastUpdateTime;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 日志标识（UUID）。 */
    public String id() {
        return id;
    }

    public String businessType() {
        return businessType;
    }

    public String businessKeyName() {
        return businessKeyName;
    }

    public String businessKey() {
        return businessKey;
    }

    /** {@code IN_PARAM} / {@code OUT_PARAM}；未命中为 {@code null}。 */
    public String businessKeySource() {
        return businessKeySource;
    }

    /** 命中的 SpEL 表达式原文；未命中为 {@code null}。 */
    public String businessKeyPath() {
        return businessKeyPath;
    }

    public String operationType() {
        return operationType;
    }

    /** {@code SUCCESS} / {@code FAILURE} / {@code UNKNOWN}。 */
    public String operationResult() {
        return operationResult;
    }

    public String userId() {
        return userId;
    }

    public String userType() {
        return userType;
    }

    public String clientIp() {
        return clientIp;
    }

    public String traceId() {
        return traceId;
    }

    public String applicationName() {
        return applicationName;
    }

    public String businessDescription() {
        return businessDescription;
    }

    public String className() {
        return className;
    }

    public String methodName() {
        return methodName;
    }

    /** {@code null} / {@link String} / {@link java.util.Map} 三形态，见类注释。 */
    public Object inputParam() {
        return inputParam;
    }

    /** {@code null} / {@link String} / {@link java.util.Map} 三形态，见类注释。 */
    public Object outputParam() {
        return outputParam;
    }

    /** 入参脱敏字段名名单；未声明时为空 List（不为 {@code null}）。 */
    public List<String> inputMaskFields() {
        return inputMaskFields;
    }

    /** 出参脱敏字段名名单；未声明时为空 List（不为 {@code null}）。 */
    public List<String> outputMaskFields() {
        return outputMaskFields;
    }

    public String exceptionType() {
        return exceptionType;
    }

    public String exceptionSummary() {
        return exceptionSummary;
    }

    public String failureReason() {
        return failureReason;
    }

    public LocalDateTime operationTime() {
        return operationTime;
    }

    public String systemTimezone() {
        return systemTimezone;
    }

    public LocalDateTime createdTime() {
        return createdTime;
    }

    public LocalDateTime lastUpdateTime() {
        return lastUpdateTime;
    }

    /** 组装器；只在调用线程内使用一次，随即 {@code build()} 冻结。 */
    public static final class Builder {

        private String id;
        private String businessType;
        private String businessKeyName;
        private String businessKey;
        private String businessKeySource;
        private String businessKeyPath;
        private String operationType;
        private String operationResult;
        private String userId;
        private String userType;
        private String clientIp;
        private String traceId;
        private String applicationName;
        private String businessDescription;
        private String className;
        private String methodName;
        private Object inputParam;
        private Object outputParam;
        private List<String> inputMaskFields;
        private List<String> outputMaskFields;
        private String exceptionType;
        private String exceptionSummary;
        private String failureReason;
        private LocalDateTime operationTime;
        private String systemTimezone;
        private LocalDateTime createdTime;
        private LocalDateTime lastUpdateTime;

        public Builder id(String v) {
            this.id = v;
            return this;
        }

        public Builder businessType(String v) {
            this.businessType = v;
            return this;
        }

        public Builder businessKeyName(String v) {
            this.businessKeyName = v;
            return this;
        }

        public Builder businessKey(String v) {
            this.businessKey = v;
            return this;
        }

        public Builder businessKeySource(String v) {
            this.businessKeySource = v;
            return this;
        }

        public Builder businessKeyPath(String v) {
            this.businessKeyPath = v;
            return this;
        }

        public Builder operationType(String v) {
            this.operationType = v;
            return this;
        }

        public Builder operationResult(String v) {
            this.operationResult = v;
            return this;
        }

        public Builder userId(String v) {
            this.userId = v;
            return this;
        }

        public Builder userType(String v) {
            this.userType = v;
            return this;
        }

        public Builder clientIp(String v) {
            this.clientIp = v;
            return this;
        }

        public Builder traceId(String v) {
            this.traceId = v;
            return this;
        }

        public Builder applicationName(String v) {
            this.applicationName = v;
            return this;
        }

        public Builder businessDescription(String v) {
            this.businessDescription = v;
            return this;
        }

        public Builder className(String v) {
            this.className = v;
            return this;
        }

        public Builder methodName(String v) {
            this.methodName = v;
            return this;
        }

        public Builder inputParam(Object v) {
            this.inputParam = v;
            return this;
        }

        public Builder outputParam(Object v) {
            this.outputParam = v;
            return this;
        }

        public Builder inputMaskFields(List<String> v) {
            this.inputMaskFields = v;
            return this;
        }

        public Builder outputMaskFields(List<String> v) {
            this.outputMaskFields = v;
            return this;
        }

        public Builder exceptionType(String v) {
            this.exceptionType = v;
            return this;
        }

        public Builder exceptionSummary(String v) {
            this.exceptionSummary = v;
            return this;
        }

        public Builder failureReason(String v) {
            this.failureReason = v;
            return this;
        }

        public Builder operationTime(LocalDateTime v) {
            this.operationTime = v;
            return this;
        }

        public Builder systemTimezone(String v) {
            this.systemTimezone = v;
            return this;
        }

        public Builder createdTime(LocalDateTime v) {
            this.createdTime = v;
            return this;
        }

        public Builder lastUpdateTime(LocalDateTime v) {
            this.lastUpdateTime = v;
            return this;
        }

        public AuditContext build() {
            return new AuditContext(this);
        }
    }
}
