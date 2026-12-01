package ru.vtb.selftest.runner;

import org.testng.TestNG;
import org.testng.annotations.Test;
import org.testng.xml.XmlSuite;
import ru.vtb.core.common.test_runners.RunLifecycle;
import ru.vtb.core.common.test_runners.TestCatalog;
import ru.vtb.core.common.test_runners.TestSelection;
import ru.vtb.core.data.static_data.KafkaCluster;
import ru.vtb.core.utils.kafka.KafkaRuntimeRegistry;
import ru.vtb.selftest.runner.fixtures.ExecutionLog;

import java.util.ArrayList;
import java.util.List;

import static org.testng.Assert.*;

/**
 * Два сьюта (обычный и serial) в одном запуске TestNG: общие ресурсы (Kafka) стартуют и закрываются ОДИН раз
 * на запуск, а не на каждый сьют; TestNGListener в управляемом запуске Kafka не трогает.
 */
public class RunLifecycleTest {

    @Test(groups = {"selftest"}, description = "begin/end — по одному разу на два сьюта; порядок выполнения: обычные -> serial")
    public void resourcesStartOncePerRun() {
        TestCatalog catalog = TestCatalog.scan("ru.vtb.selftest.runner.fixtures", getClass().getClassLoader());
        List<XmlSuite> suites = TestSelection.fromServices(catalog, "batm-acc,batm-bin").toSuites(4);
        assertEquals(suites.size(), 2);

        List<String> events = new ArrayList<>();
        RunLifecycle.Hooks hooks = new RunLifecycle.Hooks() {
            @Override
            public void begin() {
                events.add("begin");
            }

            @Override
            public void end() {
                events.add("end after " + ExecutionLog.executed().size() + " tests");
            }
        };
        ExecutionLog.clear();
        TestNG testNG = new TestNG();
        testNG.setOutputDirectory("target/selftest-nested-testng");
        testNG.setXmlSuites(suites);

        RunLifecycle.run(testNG, hooks);

        assertEquals(testNG.getStatus(), 0, "оба сьюта прошли");
        assertEquals(events, List.of("begin", "end after 5 tests"), "ресурсы стартуют и закрываются один раз на запуск");
        List<String> executed = ExecutionLog.executed();
        assertEquals(executed.size(), 5, executed.toString());
        assertEquals(executed.get(executed.size() - 1), "FX-4", "serial-тест выполняется последним: " + executed);
        assertFalse(RunLifecycle.isManaged(), "после запуска флаг снят");
        for (KafkaCluster cluster : KafkaCluster.values()) {
            assertNull(KafkaRuntimeRegistry.runtime(cluster), "TestNGListener не должен запускать Kafka: " + cluster);
        }
    }

    @Test(groups = {"selftest"}, description = "Ошибка begin (Kafka не стартовал) — end всё равно выполняется, ошибка пробрасывается")
    public void endRunsWhenBeginFails() {
        List<String> events = new ArrayList<>();
        RuntimeException e = expectThrows(RuntimeException.class, () -> RunLifecycle.run(new TestNG(), new RunLifecycle.Hooks() {
            @Override
            public void begin() {
                events.add("begin");
                throw new IllegalStateException("kafka down");
            }

            @Override
            public void end() {
                events.add("end");
            }
        }));
        assertEquals(e.getMessage(), "kafka down");
        assertEquals(events, List.of("begin", "end"));
        assertFalse(RunLifecycle.isManaged());
    }
}
