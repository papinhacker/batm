package ru.vtb.selftest.runner.fixtures.archive;

import io.qameta.allure.TmsLink;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;

/** Фикстура: архивный тест (подпакет archive) — не выбирается, его id — ошибка «тест в архиве». */
public class ArchivedFixture {

    @Test(groups = {Groups.BATM_ACC})
    @TmsLink("FX-9")
    public void archived() {
        throw new AssertionError("архивный тест не должен запускаться");
    }
}
