package ru.vtb.selftest.runner.fixtures;

import io.qameta.allure.TmsLink;
import org.testng.annotations.Listeners;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;
import ru.vtb.core.common.listeners.TestNGListener;

/** Фикстура: однопоточный тест (serial). */
@Listeners(TestNGListener.class)
public class SerialFixture {

    @Test(groups = {Groups.BATM_ACC, Groups.SERIAL})
    @TmsLink("FX-4")
    public void serial() {
        ExecutionLog.record("FX-4");
    }
}
