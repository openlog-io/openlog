package io.github.openlog.openlog.interceptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.Logger;

import io.github.openlog.openlog.TestInvocations;
import io.github.openlog.openlog.annotation.LogAudit;
import io.github.openlog.openlog.annotation.OperationType;
import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.OpenLogHostDeclaration.ResultJudgement;
import io.github.openlog.openlog.context.OperationResult;
import io.github.openlog.openlog.context.OperationResultResolver;
import io.github.openlog.openlog.resolver.FailureInfoResolver;
import io.github.openlog.openlog.resolver.SpelEvaluator;

/**
 * 结果判定：四级优先级（规格 §6.4-2、测试用例清单 TC-RJ-01 ~ TC-RJ-12）。
 *
 * <p><b>"只记一次"用注入的 Logger 替身断言</b>（{@code verify(times(1))}）：测试类路径上
 * 刻意没有任何 SLF4J provider（见 POM 对 starter-logging 的排除），所以不抓取真实日志、
 * 而是直接断言"到底调用了几次 warn"——比抓日志更精确，也不依赖日志实现。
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
class ResultJudgeTest {

    static class Audit {
        private final String auditResult;

        Audit(String auditResult) {
            this.auditResult = auditResult;
        }

        public String getAuditResult() {
            return auditResult;
        }
    }

    static class Fixtures {

        /** 无方法级判据（回落宿主级）。 */
        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "无方法级判据")
        void noMethodLevel(Object b) {
        }

        /** 有方法级判据。 */
        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "有方法级判据", successExpression = "#b.auditResult == 'PASS'")
        void methodLevel(Object b) {
        }

        /** void 方法：`#result`/`#return` 为 null。 */
        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "void 方法")
        void voidMethod() {
        }

        /** 表达式语法错误（ResultJudge 不预编译，只求值 -> 落空）。 */
        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "语法错误的判据", successExpression = "#b.auditResult =====")
        void brokenExpression(Object b) {
        }
    }

    private final SpelEvaluator spel = SpelEvaluator.instance();
    private final FailureInfoResolver failureInfo = new FailureInfoResolver(spel);
    private final Logger logger = mock(Logger.class);
    private final WarnOnce warnOnce = new WarnOnce(logger);
    private final ResultJudge judge = new ResultJudge(spel, failureInfo, warnOnce);

    private static LogAudit annotation(String method, Class<?>... parameterTypes) {
        return TestInvocations.method(Fixtures.class, method, parameterTypes).getAnnotation(LogAudit.class);
    }

    private static ResultJudgement judgement(String successExpression, String failureInfoExpression) {
        return new ResultJudgement() {
            @Override
            public String successExpression() {
                return successExpression;
            }

            @Override
            public String failureInfoExpression() {
                return failureInfoExpression;
            }
        };
    }

    // ===== 第 1 级：异常终态 =====

    @Test
    @DisplayName("TC-RJ-01 抛异常 -> FAILURE 终态，不求值表达式、不询问 resolver")
    void exceptionIsTerminal() {
        AtomicInteger resolverCalls = new AtomicInteger();
        ResultJudgement judgement = new ResultJudgement() {
            @Override
            public String successExpression() {
                return "#b.auditResult == 'PASS'";   // 若被求值会判成功
            }

            @Override
            public OperationResultResolver resolver() {
                return (inv, result) -> {
                    resolverCalls.incrementAndGet();
                    return OperationResult.success();
                };
            }
        };

        JudgedResult judged = judge.judge(annotation("methodLevel", Object.class), judgement,
                TestInvocations.of(TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("PASS")),
                null, new IllegalStateException("boom"));

        assertThat(judged.operationResult()).isEqualTo("FAILURE");
        assertThat(resolverCalls.get()).as("异常路径不得询问 resolver").isZero();
    }

    @Test
    @DisplayName("TC-RJ-02 异常路径：写 exception_type，failure_reason 留空")
    void exceptionTypeIsRecordedAndFailureReasonStaysEmpty() {
        JudgedResult judged = judge.judge(annotation("voidMethod"), null,
                TestInvocations.of(TestInvocations.method(Fixtures.class, "voidMethod")),
                null, new IllegalArgumentException("金额非法"));

        assertThat(judged.operationResult()).isEqualTo("FAILURE");
        assertThat(judged.exceptionType()).isEqualTo(IllegalArgumentException.class.getName());
        assertThat(judged.exceptionSummary()).isEqualTo("金额非法");
        assertThat(judged.failureReason()).as("异常路径不写 failure_reason（两列互斥）").isNull();
    }

    // ===== 第 2 级：resolver 表态 =====

    @Test
    @DisplayName("TC-RJ-03 resolver 表态：成功/失败，reason -> failure_reason")
    void resolverDecisionWins() {
        AuditInvocation inv = TestInvocations.of(TestInvocations.method(Fixtures.class, "voidMethod"));

        JudgedResult success = judge.judge(annotation("voidMethod"),
                new ResultJudgement() {
                    @Override
                    public OperationResultResolver resolver() {
                        return (i, r) -> OperationResult.success();
                    }
                }, inv, null, null);
        assertThat(success.operationResult()).isEqualTo("SUCCESS");
        assertThat(success.failureReason()).isNull();

        JudgedResult failure = judge.judge(annotation("voidMethod"),
                new ResultJudgement() {
                    @Override
                    public OperationResultResolver resolver() {
                        return (i, r) -> OperationResult.failure("余额不足");
                    }
                }, inv, null, null);
        assertThat(failure.operationResult()).isEqualTo("FAILURE");
        assertThat(failure.failureReason()).isEqualTo("余额不足");
    }

    @Test
    @DisplayName("TC-RJ-04 resolver 未表态（null / UNKNOWN）-> 下探第 3 级判据表达式")
    void undecidedResolverFallsThrough() {
        AuditInvocation inv = TestInvocations.of(
                TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("PASS"));
        LogAudit annotation = annotation("methodLevel", Object.class);

        for (OperationResult undecided : new OperationResult[] {null, OperationResult.UNKNOWN}) {
            JudgedResult judged = judge.judge(annotation, new ResultJudgement() {
                @Override
                public OperationResultResolver resolver() {
                    return (i, r) -> undecided;
                }
            }, inv, new Audit("PASS"), null);

            assertThat(judged.operationResult())
                    .as("resolver 返回 %s 时应由方法级判据决定", undecided)
                    .isEqualTo("SUCCESS");
        }
    }

    // ===== 第 3 级：判据表达式（方法级优先于宿主级）=====

    @Test
    @DisplayName("TC-RJ-05 方法级 successExpression 优先于宿主级")
    void methodLevelWinsOverHostLevel() {
        // 宿主级判据会判失败（"#return.nope" 落空 -> 本来会 UNKNOWN；这里给它一条会判 false 的），
        // 方法级判据判成功 —— 结果必须是成功
        JudgedResult judged = judge.judge(annotation("methodLevel", Object.class),
                judgement("#b.auditResult == 'NOPE'", null),
                TestInvocations.of(TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("PASS")),
                new Audit("PASS"), null);

        assertThat(judged.operationResult()).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("TC-RJ-06 方法级为空 -> 回落宿主级")
    void fallsBackToHostLevel() {
        JudgedResult judged = judge.judge(annotation("noMethodLevel", Object.class),
                judgement("#b.auditResult == 'PASS'", null),
                TestInvocations.of(TestInvocations.method(Fixtures.class, "noMethodLevel", Object.class), new Audit("PASS")),
                new Audit("PASS"), null);

        assertThat(judged.operationResult()).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("TC-RJ-07 判据为 false -> FAILURE，且 failureInfoExpression -> failure_reason")
    void falseVerdictIsBusinessFailure() {
        JudgedResult judged = judge.judge(annotation("methodLevel", Object.class),
                judgement(null, "#b.auditResult"),
                TestInvocations.of(TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("NOPE")),
                new Audit("NOPE"), null);

        assertThat(judged.operationResult()).isEqualTo("FAILURE");
        assertThat(judged.failureReason()).isEqualTo("NOPE");
        assertThat(judged.exceptionSummary()).as("业务失败路径不写 exception_summary").isNull();
    }

    @Test
    @DisplayName("TC-RJ-08 判据落空 -> UNKNOWN + 首次 WARN，且只记一次（第二次不重复）")
    void missYieldsUnknownAndWarnsOnlyOnce() {
        LogAudit annotation = annotation("brokenExpression", Object.class);
        ResultJudgement judgement = judgement(null, null);
        AuditInvocation inv = TestInvocations.of(
                TestInvocations.method(Fixtures.class, "brokenExpression", Object.class), new Audit("PASS"));

        JudgedResult first = judge.judge(annotation, judgement, inv, new Audit("PASS"), null);
        JudgedResult second = judge.judge(annotation, judgement, inv, new Audit("PASS"), null);

        assertThat(first.operationResult()).isEqualTo("UNKNOWN");
        assertThat(second.operationResult()).isEqualTo("UNKNOWN");
        assertThat(warnOnce.hasFired("judge-miss:" + annotation.successExpression())).isTrue();
        // 两次判定、同一个表达式 -> 只输出一条 WARN
        verify(logger, times(1)).warn(anyString());
    }

    // ===== 第 4 级：没有判据 =====

    @Test
    @DisplayName("TC-RJ-09 两处判据都没有 -> UNKNOWN（不等同于成功）")
    void noCriterionYieldsUnknown() {
        JudgedResult judged = judge.judge(annotation("noMethodLevel", Object.class),
                judgement(null, null),
                TestInvocations.of(TestInvocations.method(Fixtures.class, "noMethodLevel", Object.class), new Audit("PASS")),
                new Audit("PASS"), null);

        assertThat(judged.operationResult()).isEqualTo("UNKNOWN");
        assertThat(judged.failureReason()).isNull();
    }

    @Test
    @DisplayName("TC-RJ-10 void 方法 + 宿主级表达式 -> 落空 -> UNKNOWN（并告警一次）")
    void voidMethodWithHostLevelExpressionMisses() {
        JudgedResult judged = judge.judge(annotation("voidMethod"),
                judgement("#result.ReturnCode == 200", null),
                TestInvocations.of(TestInvocations.method(Fixtures.class, "voidMethod")),
                null, null);

        assertThat(judged.operationResult()).isEqualTo("UNKNOWN");
        verify(logger, times(1)).warn(anyString());
    }

    @Test
    @DisplayName("TC-RJ-11 void 方法 + 方法级从入参求值 -> 能正确判出 SUCCESS / FAILURE")
    void voidMethodWithMethodLevelCriterionFromArgument() {
        AuditInvocation pass = TestInvocations.of(
                TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("PASS"));
        AuditInvocation fail = TestInvocations.of(
                TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("REJECT"));

        assertThat(judge.judge(annotation("methodLevel", Object.class), null, pass, null, null).operationResult())
                .isEqualTo("SUCCESS");
        assertThat(judge.judge(annotation("methodLevel", Object.class), null, fail, null, null).operationResult())
                .isEqualTo("FAILURE");
    }

    @Test
    @DisplayName("TC-RJ-12 resolver 抛异常 -> 按未表态处理，不冒泡到业务")
    void resolverExceptionIsSwallowed() {
        Logger localLogger = mock(Logger.class);
        ResultJudge local = new ResultJudge(spel, failureInfo, new WarnOnce(localLogger));

        JudgedResult judged = local.judge(annotation("methodLevel", Object.class), new ResultJudgement() {
            @Override
            public String successExpression() {
                return "#b.auditResult == 'PASS'";
            }

            @Override
            public OperationResultResolver resolver() {
                return (i, r) -> {
                    throw new IllegalStateException("使用方判定代码故障");
                };
            }
        }, TestInvocations.of(TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("PASS")),
                new Audit("PASS"), null);

        assertThat(judged.operationResult()).as("resolver 故障后应下探到判据表达式").isEqualTo("SUCCESS");
        verify(localLogger, never()).error(anyString());
    }

    // ===== 第 2 级与第 3 级对称：resolver 不表态 + 无表达式可下探 =====

    /** 恒定"不表态"的 resolver（返回 null）——模拟"定位不到要判定的对象"。 */
    static class AlwaysUndecided implements OperationResultResolver {
        @Override
        public OperationResult resolve(AuditInvocation inv, Object result) {
            return null;
        }
    }

    private static ResultJudgement undecidedResolverJudgement(String successExpression) {
        return new ResultJudgement() {
            @Override
            public String successExpression() {
                return successExpression;
            }

            @Override
            public OperationResultResolver resolver() {
                return new AlwaysUndecided();
            }
        };
    }

    @Test
    @DisplayName("TC-RJ-13 resolver 不表态且无表达式可下探 -> UNKNOWN + 首次 WARN，且只记一次")
    void undecidedResolverWithoutExpressionWarnsOnce() {
        ResultJudgement judgement = undecidedResolverJudgement(null);
        AuditInvocation inv = TestInvocations.of(TestInvocations.method(Fixtures.class, "voidMethod"));

        JudgedResult first = judge.judge(annotation("voidMethod"), judgement, inv, null, null);
        JudgedResult second = judge.judge(annotation("voidMethod"), judgement, inv, null, null);

        assertThat(first.operationResult()).isEqualTo("UNKNOWN");
        assertThat(second.operationResult()).isEqualTo("UNKNOWN");
        assertThat(warnOnce.hasFired("resolver-undecided:" + AlwaysUndecided.class.getName())).isTrue();

        // 两次判定 -> 只输出一条 WARN（否则每条审计刷一行，告警变噪音＝静默）
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(logger, times(1)).warn(captor.capture());
        assertThat(captor.getValue())
                .as("文案必须点明后果：operation_result 会一律记 UNKNOWN")
                .contains("UNKNOWN");
    }

    @Test
    @DisplayName("TC-RJ-14 resolver 不表态但有表达式可下探 -> 不按\"不表态\"告警（由第 3 级接管）")
    void undecidedResolverWithExpressionDoesNotWarnUndecided() {
        AuditInvocation inv = TestInvocations.of(
                TestInvocations.method(Fixtures.class, "methodLevel", Object.class), new Audit("PASS"));

        JudgedResult judged = judge.judge(annotation("methodLevel", Object.class),
                undecidedResolverJudgement("#b.auditResult == 'NOPE'"), inv, new Audit("PASS"), null);

        assertThat(judged.operationResult()).as("方法级判据判成功").isEqualTo("SUCCESS");
        assertThat(warnOnce.hasFired("resolver-undecided:" + AlwaysUndecided.class.getName()))
                .as("有表达式可下探时不属漏配，不得告警")
                .isFalse();
        verify(logger, never()).warn(anyString());
    }

    @Test
    @DisplayName("TC-RJ-15 未声明判定组的宿主（resolver 为 null）不触发不表态告警")
    void noResolverNeverTriggersUndecidedWarning() {
        JudgedResult judged = judge.judge(annotation("voidMethod"), judgement(null, null),
                TestInvocations.of(TestInvocations.method(Fixtures.class, "voidMethod")), null, null);

        assertThat(judged.operationResult()).isEqualTo("UNKNOWN");
        assertThat(warnOnce.hasFired("resolver-undecided:" + AlwaysUndecided.class.getName())).isFalse();
        verify(logger, never()).warn(anyString());
    }
}
