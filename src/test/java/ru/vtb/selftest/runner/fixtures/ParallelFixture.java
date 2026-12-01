package ru.vtb.selftest.runner.fixtures;

import io.qameta.allure.TmsLink;
import io.qameta.allure.TmsLinks;
import org.testng.annotations.Listeners;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;
import ru.vtb.core.common.listeners.TestNGListener;

/** Фикстура для выбора тестов: обычные (не serial) тесты, слушатель — как у настоящих тестов. */
@Listeners(TestNGListener.class)
public class ParallelFixture {

    @Test(groups = {Groups.BATM_ACC})
    @TmsLink("FX-1")
    public void first() {
        ExecutionLog.record("FX-1");
    }

    @Test(groups = {Groups.BATM_ACC})
    @TmsLink("FX-2")
    public void second() {
        ExecutionLog.record("FX-2");
    }

    @Test(groups = {Groups.BATM_BIN})
    @TmsLink("FX-3")
    public void otherService() {
        ExecutionLog.record("FX-3");
    }

    @Test(groups = {Groups.BATM_BIN})
    @TmsLinks({@TmsLink("FX-5"), @TmsLink("FX-6")})
    public void twoLinks() {
        ExecutionLog.record("FX-5/6");
    }
}
