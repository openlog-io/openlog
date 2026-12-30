package io.github.openlog.openlog.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 解析链求值（规格 §5、测试用例清单 TC-HC-01 ~ TC-HC-08）。
 *
 * <p>核心语义：<b>逐字段沿链取第一个非 {@code null} 结果</b>；{@code null} ＝"我不表态"，
 * 因此<b>无法用 {@code null} 显式清空</b>某个默认值——有此需求时返回空字符串（链即停止）。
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
class HostContextResolverChainTest {

    /** 最小可用的 AuditInvocation：本测试的解析器都不看入参。 */
    static AuditInvocation invocation() {
        return new AuditInvocation() {
            @Override
            public Method method() {
                return NO_OP;
            }

            @Override
            public Object[] args() {
                return new Object[0];
            }

            @Override
            public Object target() {
                return null;
            }

            @Override
            public Object hostRequest() {
                return null;
            }

            @Override
            public <T> T argAt(int index, Class<T> type) {
                return null;
            }
        };
    }

    private static final Method NO_OP;

    static {
        try {
            NO_OP = HostContextResolverChainTest.class.getDeclaredMethod("noOp");
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    void noOp() {
    }

    @Test
    @DisplayName("TC-HC-01 逐字段首值优先：链上第一个非 null 即止")
    void firstNonNullWins() {
        HostContextResolver first = resolver("u1", "1.1.1.1", "t1");
        HostContextResolver second = resolver("u2", "2.2.2.2", "t2");
        HostContextResolverChain chain = new HostContextResolverChain(List.of(first, second));

        AuditInvocation inv = invocation();
        assertThat(chain.resolveUserId(inv)).isEqualTo("u1");
        assertThat(chain.resolveClientIp(inv)).isEqualTo("1.1.1.1");
        assertThat(chain.resolveTraceId(inv)).isEqualTo("t1");
    }

    @Test
    @DisplayName("TC-HC-02 返回 null ＝不表态 -> 继续下探")
    void nullFallsThrough() {
        HostContextResolver silent = new HostContextResolver() {
        };
        HostContextResolver provider = resolver(null, "2.2.2.2", null);
        HostContextResolverChain chain = new HostContextResolverChain(List.of(silent, provider));

        assertThat(chain.resolveClientIp(invocation())).isEqualTo("2.2.2.2");
        assertThat(chain.resolveUserId(invocation())).isNull();
    }

    @Test
    @DisplayName("TC-HC-03 返回空字符串 -> 链停止且该字段为空（表达\"显式清空\"）")
    void emptyStringStopsTheChain() {
        HostContextResolver clearing = resolver(null, "", null);
        HostContextResolver later = resolver(null, "9.9.9.9", null);
        HostContextResolverChain chain = new HostContextResolverChain(List.of(clearing, later));

        assertThat(chain.resolveClientIp(invocation())).isEmpty();
    }

    @Test
    @DisplayName("TC-HC-04 解析器抛异常 -> 按取不到处理，不冒泡，继续下探")
    void exceptionDoesNotPropagate() {
        HostContextResolver throwing = new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                throw new IllegalStateException("使用方解析器故障");
            }

            @Override
            public String resolveClientIp(AuditInvocation inv) {
                throw new IllegalStateException("使用方解析器故障");
            }
        };
        HostContextResolver provider = resolver("u-ok", "10.0.0.1", null);
        HostContextResolverChain chain = new HostContextResolverChain(List.of(throwing, provider));

        assertThat(chain.resolveUserId(invocation())).isEqualTo("u-ok");
        assertThat(chain.resolveClientIp(invocation())).isEqualTo("10.0.0.1");
    }

    @Test
    @DisplayName("TC-HC-05 逐字段独立：只覆写 userId 时，clientIp 仍走到后面的解析器")
    void fieldsAreResolvedIndependently() {
        HostContextResolver onlyUserId = new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                return "u1";
            }
        };
        HostContextResolver onlyClientIp = resolver(null, "10.0.0.1", null);
        HostContextResolverChain chain = new HostContextResolverChain(List.of(onlyUserId, onlyClientIp));

        assertThat(chain.resolveUserId(invocation())).isEqualTo("u1");
        assertThat(chain.resolveClientIp(invocation())).isEqualTo("10.0.0.1");
    }

    @Test
    @DisplayName("TC-HC-06 hasUserIdProvider：覆写了为 true，全不覆写为 false")
    void detectsUserIdProvider() {
        assertThat(new HostContextResolverChain(List.of(new HostContextResolver() {
        })).hasUserIdProvider()).isFalse();

        assertThat(new HostContextResolverChain(List.of(resolver("u", null, null))).hasUserIdProvider()).isTrue();

        assertThat(new HostContextResolverChain(Collections.emptyList()).hasUserIdProvider()).isFalse();
    }

    @Test
    @DisplayName("TC-HC-07 链为空 -> 三个字段都返回 null，不抛异常")
    void emptyChainYieldsNulls() {
        HostContextResolverChain chain = new HostContextResolverChain(Collections.emptyList());

        AuditInvocation inv = invocation();
        assertThat(chain.resolveUserId(inv)).isNull();
        assertThat(chain.resolveClientIp(inv)).isNull();
        assertThat(chain.resolveTraceId(inv)).isNull();
        assertThat(chain.size()).isZero();
    }

    @Test
    @DisplayName("TC-HC-08 三个字段分别独立求值：userId 命中链头、clientIp 命中链尾")
    void eachFieldWalksTheChainSeparately() {
        HostContextResolver head = new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                return "u-head";
            }
        };
        HostContextResolver tail = resolver(null, "10.0.0.9", "trace-tail");
        HostContextResolverChain chain = new HostContextResolverChain(List.of(head, tail));

        AuditInvocation inv = invocation();
        assertThat(chain.resolveUserId(inv)).isEqualTo("u-head");
        assertThat(chain.resolveClientIp(inv)).isEqualTo("10.0.0.9");
        assertThat(chain.resolveTraceId(inv)).isEqualTo("trace-tail");
    }

    // ===== TC-HC-09：诊断出口（V3.32）=====

    @Test
    @DisplayName("TC-HC-09 解析器抛异常 -> 诊断出口收到 (实现类名, 报文)，且【取值行为一字不变】")
    void resolverFailureIsReportedToDiagnostics() {
        HostContextResolver throwing = new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                throw new IllegalStateException("使用方解析器故障");
            }
        };
        HostContextResolver provider = resolver("u-ok", null, null);

        List<String> keys = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        HostContextResolverChain chain =
                new HostContextResolverChain(List.of(throwing, provider), (key, message) -> {
                    keys.add(key);
                    messages.add(message);
                });

        // ① 取值行为不变：仍然按"取不到"继续下探（TC-HC-04 守的就是这条，此处再固一次）
        assertThat(chain.resolveUserId(invocation())).isEqualTo("u-ok");

        // ② 但这件事被说出来了——否则"解析器一直抛"与"宿主没写解析器"在数据上完全一样：
        //    两者都是 user_id 恒空 + user_type=SYSTEM，运维无从区分。
        assertThat(keys).containsExactly(throwing.getClass().getName());
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0))
                .as("报文要**点名是哪个扩展点**、并含实现类名与后果——否则收到告警也不知道"
                        + "该去改哪、要不要紧急处理")
                .contains("resolveUserId")
                .contains(throwing.getClass().getName())
                .contains("SYSTEM");
    }

    @Test
    @DisplayName("TC-HC-09b 键是【实现类名】而非报文：报文含异常文本、每次都不同，拿它当键就永远去不了重")
    void diagnosticKeyIsTheResolverTypeNotTheMessage() {
        HostContextResolver throwing = new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                // 每次都换一个异常消息，模拟"报文会变"
                throw new IllegalStateException("故障-" + System.nanoTime());
            }
        };
        List<String> keys = new ArrayList<>();
        HostContextResolverChain chain =
                new HostContextResolverChain(List.of(throwing), (key, message) -> keys.add(key));

        // 两次求值 → 出口被调用两次（去重是调用方的事），但**两次的键必须相同**，
        // 否则装配方那边的 WarnOnce 会每次都认为是新问题。
        chain.resolveUserId(invocation());
        chain.resolveUserId(invocation());

        assertThat(keys).hasSize(2);
        assertThat(keys.get(0)).isEqualTo(keys.get(1)).isEqualTo(throwing.getClass().getName());
    }

    @Test
    @DisplayName("TC-HC-09c 不传诊断出口（默认构造）-> 静默，行为与引入本出口之前逐字相同")
    void defaultConstructorStaysSilent() {
        HostContextResolver throwing = new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                throw new IllegalStateException("故障");
            }
        };
        HostContextResolverChain chain = new HostContextResolverChain(List.of(throwing));

        // 不抛异常、继续下探——与 TC-HC-04 一致。这条守的是"既有调用方（含测试）不受影响"。
        assertThat(chain.resolveUserId(invocation())).isNull();
    }

    /** 一个同时覆盖三个字段的解析器；传 null 表示该字段不表态。 */
    private static HostContextResolver resolver(String userId, String clientIp, String traceId) {
        return new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                return userId;
            }

            @Override
            public String resolveClientIp(AuditInvocation inv) {
                return clientIp;
            }

            @Override
            public String resolveTraceId(AuditInvocation inv) {
                return traceId;
            }
        };
    }
}
