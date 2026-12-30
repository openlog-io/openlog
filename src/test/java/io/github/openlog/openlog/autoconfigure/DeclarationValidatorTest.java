package io.github.openlog.openlog.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.Logger;

import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.OpenLogHostDeclaration;
import io.github.openlog.openlog.context.HostContextResolver;
import io.github.openlog.openlog.context.HostContextResolverChain;
import io.github.openlog.openlog.context.OperationResultResolver;
import io.github.openlog.openlog.context.TraceIdSource;
import io.github.openlog.openlog.resolver.SpelEvaluator;
import io.github.openlog.openlog.storage.WriteMode;

/**
 * 宿主声明的启动校验（规格 §7 的处理表、测试用例清单 TC-DV-01 ~ TC-DV-12）。
 *
 * <p><b>断言的是"级别 + 文案关键词"</b>（规格 §7 明确要求文案至少覆盖"后果"一栏）：
 * 注入 Logger 替身，用 {@code verify} 断言调用了 warn 还是 info、以及文案含不含后果关键词。
 * 这比抓真实日志更精确，也不依赖任何日志实现（测试类路径上没有 SLF4J provider）。
 *
 * <p>贯穿本类的一条原则：<b>"未表态"与"明确弃权"必须可区分</b>——前者 WARN、后者 INFO。
 * 否则批处理宿主会永远背一条消不掉的告警，而告警一旦变成噪音就等同于静默。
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
class DeclarationValidatorTest {

    private final SpelEvaluator spel = SpelEvaluator.instance();
    private final Logger logger = mock(Logger.class);
    private final DeclarationValidator validator = new DeclarationValidator(spel, logger);

    private static HostContextResolverChain noResolvers() {
        return new HostContextResolverChain(Collections.emptyList());
    }

    private static HostContextResolverChain withUserIdResolver() {
        return new HostContextResolverChain(List.of(new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                return "u1";
            }
        }));
    }

    /** 一个可逐项定制的声明。 */
    private static OpenLogHostDeclaration declaration(String appName, String datasourceName, TraceIdSource traceId) {
        return new OpenLogHostDeclaration() {
            @Override
            public Identity identity() {
                return new Identity() {
                    @Override
                    public String applicationName() {
                        return appName;
                    }

                    @Override
                    public String datasourceBeanName() {
                        return datasourceName;
                    }

                    @Override
                    public TraceIdSource traceId() {
                        return traceId;
                    }
                };
            }
        };
    }

    private static OpenLogHostDeclaration withJudgement(OpenLogHostDeclaration.ResultJudgement judgement) {
        return new OpenLogHostDeclaration() {
            @Override
            public Identity identity() {
                return declaration("app", "ds", TraceIdSource.NONE).identity();
            }

            @Override
            public ResultJudgement resultJudgement() {
                return judgement;
            }
        };
    }

    // ===== TC-DV-01：声明缺失的汇总告警 =====

    @Test
    @DisplayName("TC-DV-01 没有声明 bean -> 一条汇总 WARN（含三项后果）且按降级取值，不阻断")
    void missingDeclarationIsSummarised() {
        DeclarationInfo info = validator.validate(null, noResolvers(), false, WriteMode.DB);

        assertThat(info.applicationName()).isNull();
        assertThat(info.traceIdExpression()).isNull();
        assertThat(info.resultJudgement()).isNull();
        // 一条汇总 WARN 覆盖三项后果，而不是三条零散告警
        verify(logger, times(1)).warn(contains("application_name"));
        verify(logger).warn(contains("不写库"));
        verify(logger).warn(contains("trace_id"));
    }

    // ===== TC-DV-02 ~ TC-DV-03：应用名 =====

    @Test
    @DisplayName("TC-DV-02 applicationName 空白 -> WARN 且字段为空")
    void blankApplicationNameWarns() {
        DeclarationInfo info = validator.validate(
                declaration("   ", "ds", TraceIdSource.NONE), noResolvers(), false, WriteMode.DB);

        assertThat(info.applicationName()).isNull();
        verify(logger).warn(contains("applicationName"));
    }

    @Test
    @DisplayName("TC-DV-03 不回落 spring.application.name：设了该属性但未声明时字段仍为空")
    void doesNotFallBackToSpringApplicationName() {
        System.setProperty("spring.application.name", "example-trade");
        try {
            DeclarationInfo info = validator.validate(
                    declaration(null, "ds", TraceIdSource.NONE), noResolvers(), false, WriteMode.DB);

            assertThat(info.applicationName())
                    .as("应用名只能来自宿主声明，组件不读任何属性").isNull();
        } finally {
            System.clearProperty("spring.application.name");
        }
    }

    // ===== TC-DV-04 ~ TC-DV-06：traceId 的四种返回 =====

    @Test
    @DisplayName("TC-DV-04 traceId() 返回 null -> WARN（未表态）")
    void nullTraceIdWarns() {
        DeclarationInfo info = validator.validate(declaration("app", "ds", null), noResolvers(), false, WriteMode.DB);

        assertThat(info.traceIdExpression()).isNull();
        verify(logger).warn(contains("traceId"));
    }

    @Test
    @DisplayName("TC-DV-05 traceId() 给了空白表达式 -> WARN（写了等于没写）")
    void blankTraceIdExpressionWarns() {
        DeclarationInfo info = validator.validate(
                declaration("app", "ds", TraceIdSource.of("   ")), noResolvers(), false, WriteMode.DB);

        assertThat(info.traceIdExpression()).isNull();
        verify(logger).warn(contains("空白表达式"));
    }

    @Test
    @DisplayName("TC-DV-06 traceId() 返回 NONE -> INFO（合法状态，不告警）")
    void noneTraceIdIsInfoNotWarning() {
        DeclarationInfo info = validator.validate(
                declaration("app", "ds", TraceIdSource.NONE), noResolvers(), false, WriteMode.DB);

        assertThat(info.traceIdExpression()).isNull();
        verify(logger).info(contains("NONE"));
        verify(logger, never()).warn(contains("traceId"));
    }

    @Test
    @DisplayName("TC-DV-06b traceId() 给了有效表达式 -> 原样返回（预编译通过）")
    void validTraceIdExpressionIsKept() {
        DeclarationInfo info = validator.validate(
                declaration("app", "ds", TraceIdSource.of("#request.sys['globalBusinessTrackNo']")),
                noResolvers(), false, WriteMode.DB);

        assertThat(info.traceIdExpression()).isEqualTo("#request.sys['globalBusinessTrackNo']");
    }

    // ===== TC-DV-07 ~ TC-DV-10：结果判定的三态与预编译 =====

    @Test
    @DisplayName("TC-DV-07 resultJudgement() 未覆写 -> WARN（漏配）")
    void nullJudgementWarns() {
        DeclarationInfo info = validator.validate(declaration("app", "ds", TraceIdSource.NONE), noResolvers(), false, WriteMode.DB);

        assertThat(info.resultJudgement()).isNull();
        verify(logger, atLeastOnce()).warn(contains("operation_result"));
    }

    @Test
    @DisplayName("TC-DV-08 resultJudgement() 返回 NONE -> INFO，弃权 ≠ 漏配")
    void noneJudgementIsInfo() {
        DeclarationInfo info = validator.validate(
                withJudgement(OpenLogHostDeclaration.ResultJudgement.NONE), noResolvers(), false, WriteMode.DB);

        assertThat(info.resultJudgement()).isSameAs(OpenLogHostDeclaration.ResultJudgement.NONE);
        verify(logger).info(contains("不判定业务成败"));
        verify(logger, never()).warn(contains("未声明成败判定依据"));
    }

    @Test
    @DisplayName("TC-DV-09 给了实现但既无 successExpression 也无 resolver -> WARN（写了等于没写）")
    void emptyJudgementWarns() {
        DeclarationInfo info = validator.validate(withJudgement(new OpenLogHostDeclaration.ResultJudgement() {
        }), noResolvers(), false, WriteMode.DB);

        assertThat(info.resultJudgement()).isNotNull();
        verify(logger).warn(contains("写了等于没写"));
    }

    @Test
    @DisplayName("TC-DV-10 表达式预编译失败 -> WARN（含表达式与错误），且该表达式按未表态处理")
    void unparsableExpressionIsTreatedAsUndecided() {
        DeclarationInfo info = validator.validate(withJudgement(new OpenLogHostDeclaration.ResultJudgement() {
            @Override
            public String successExpression() {
                return "#return.code =====";
            }
        }), noResolvers(), false, WriteMode.DB);

        assertThat(info.resultJudgement().successExpression())
                .as("预编译失败的表达式按未表态处理，不能留到第一次请求才静默落空").isNull();
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(logger).warn(message.capture(), anyString(), anyString(), anyString());
        assertThat(message.getValue()).contains("预编译失败");
    }

    @Test
    @DisplayName("TC-DV-10b resolver 非 null -> 只登记不校验（代码判据无法预编译）")
    void resolverIsRegisteredNotValidated() {
        DeclarationInfo info = validator.validate(withJudgement(new OpenLogHostDeclaration.ResultJudgement() {
            @Override
            public OperationResultResolver resolver() {
                return (inv, result) -> null;
            }
        }), noResolvers(), false, WriteMode.DB);

        assertThat(info.resultJudgement().resolver()).isNotNull();
    }

    // ===== TC-DV-11：缺 userId 的告警判据是"是否已是 Web 宿主" =====

    @Test
    @DisplayName("TC-DV-11 已是 Web 宿主且链上无人提供 userId -> WARN（文案含 user_type=SYSTEM）")
    void webHostWithoutUserIdProviderWarns() {
        validator.validate(declaration("app", "ds", TraceIdSource.NONE), noResolvers(), true, WriteMode.DB);

        verify(logger).warn(contains("user_type=SYSTEM"));
    }

    @Test
    @DisplayName("TC-DV-11b 链上有 userId 提供者 -> 不告警")
    void userIdProviderSuppressesWarning() {
        validator.validate(declaration("app", "ds", TraceIdSource.NONE), withUserIdResolver(), true, WriteMode.DB);

        verify(logger, never()).warn(contains("user_type=SYSTEM"));
    }

    @Test
    @DisplayName("TC-DV-11c 纯非 Web 宿主 -> 不告警（没有操作主体是正常状态）")
    void nonWebHostDoesNotWarn() {
        validator.validate(declaration("app", "ds", TraceIdSource.NONE), noResolvers(), false, WriteMode.DB);

        verify(logger, never()).warn(contains("user_type=SYSTEM"));
    }

    // ===== TC-DV-12：写入目标决定"审计写到哪儿"那句后果的措辞 =====

    @Test
    @DisplayName("TC-DV-12 write-mode=file 且声明缺失 -> 汇总 WARN 明说「属配置预期」，不得称降级")
    void fileModeDoesNotCallItsOwnDestinationADegradation() {
        validator.validate(null, noResolvers(), false, WriteMode.FILE);

        // 汇总 WARN 仍在（application_name / trace_id 两项后果是真的），但第 ② 项换了说法：
        // file 模式下"不写库"是配置的目的，不是降级。继续沿用旧措辞会让运维以为出了问题，
        // 而告警一旦变成噪音就等同于静默。
        verify(logger).warn(contains("application_name"));
        verify(logger).warn(contains("write-mode=file"));
        verify(logger).warn(contains("属配置预期"));
        verify(logger, never()).warn(contains("不写库"));
    }

    // ===== TC-DV-13：identity() 整体为 null（V3.32）=====

    @Test
    @DisplayName("TC-DV-13 identity() 返回 null -> 降级 + WARN，【绝不抛异常】（改前是 NPE，会掀掉整个容器）")
    void nullIdentityIsDegradedNotFatal() {
        OpenLogHostDeclaration nullIdentity = new OpenLogHostDeclaration() {
            @Override
            public Identity identity() {
                return null;
            }
        };

        // 这一条是**守门断言**：改前 validateApplicationName 直接 .applicationName()，
        // NPE 从 @Bean openLogDeclarationInfo 冒出去 ⇒ 应用起不来，
        // 直接推翻"只提示不阻断启动"这条头号承诺。这里直接调——它抛异常测试就红。
        DeclarationInfo info = validator.validate(nullIdentity, noResolvers(), true, WriteMode.DB);

        assertThat(info).isEqualTo(DeclarationInfo.degraded());
        verify(logger).warn(contains("identity()"));
        verify(logger).warn(contains("不阻断启动"));
    }

    @Test
    @DisplayName("TC-DV-13b identity() 为 null 时不再往下走：不得出现「applicationName() 为空」这类二次告警")
    void nullIdentityShortCircuits() {
        validator.validate(new OpenLogHostDeclaration() {
            @Override
            public Identity identity() {
                return null;
            }
        }, noResolvers(), true, WriteMode.DB);

        // 三层取值都无从谈起，只有那条汇总 WARN；若继续下探会再刷一条 applicationName 的告警，
        // 而它的文案（"漏配"）会把人引向错误的方向。
        verify(logger, never()).warn(contains("applicationName"));
        verify(logger, never()).warn(contains("traceId"));
    }

    // ===== TC-DV-14：数据源名的判定归声明校验，且按 write-mode gate（V3.32，review 反馈修正）=====

    @Test
    @DisplayName("TC-DV-14 datasourceBeanName() 空白 + db 模式 -> WARN（含后果），且值为 null")
    void blankDatasourceNameWarnsInDbMode() {
        // 这一条原先由装配层的 createJdbcWriter 现读现判，于是"identity() 为 null"被两处各报一次
        // ——两个 bean 之间没有依赖边，谁也拦不住谁。收进本类后判空只发生一次。
        DeclarationInfo info = validator.validate(
                declaration("app", "   ", TraceIdSource.NONE), noResolvers(), false, WriteMode.DB);

        assertThat(info.datasourceBeanName()).isNull();
        verify(logger).warn(contains("datasourceBeanName"));
        verify(logger).warn(contains("不写库"));
    }

    @Test
    @DisplayName("TC-DV-14b 对照：同样空白但 write-mode=file -> 【不告警】（该模式不解析数据源，B7.3）")
    void blankDatasourceNameIsSilentInFileMode() {
        DeclarationInfo info = validator.validate(
                declaration("app", "   ", TraceIdSource.NONE), noResolvers(), false, WriteMode.FILE);

        assertThat(info.datasourceBeanName()).isNull();
        // file 模式下"没声明数据源"是配置预期而非漏配。在这里告警等于给每个 file 部署
        // 凭空加一条永远消不掉的告警——而告警一旦变成噪音就等同于静默（规格 B7.3）。
        verify(logger, never()).warn(contains("datasourceBeanName"));
    }

    @Test
    @DisplayName("TC-DV-14c 数据源名正常 -> 原样带出（装配层直接消费，不再自己读声明）")
    void datasourceNameIsCarriedThrough() {
        DeclarationInfo info = validator.validate(
                declaration("app", "dataSource", TraceIdSource.NONE), noResolvers(), false, WriteMode.DB);

        // **刻意不去首尾空白**：这个值来自宿主的 Java 代码而非 yml，"名字里带空格"是代码笔误。
        // 悄悄纠正它会掩盖问题；原样带出则会在装配层表现为"bean 不存在"的 WARN——那是可查的。
        assertThat(info.datasourceBeanName()).isEqualTo("dataSource");
        verify(logger, never()).warn(contains("datasourceBeanName"));
    }

    @Test
    @DisplayName("TC-DV-12b 对照：db / both 模式下仍如实说明「写不进去」，措辞按模式区分")
    void otherModesKeepTheHonestConsequence() {
        validator.validate(null, noResolvers(), false, WriteMode.DB);
        verify(logger).warn(contains("不写库"));

        // both 模式：用户配的是"两边都写"，实际只写文件是**意图未达成**，必须说清。
        validator.validate(null, noResolvers(), false, WriteMode.BOTH);
        verify(logger).warn(contains("write-mode=both"));
    }
}
