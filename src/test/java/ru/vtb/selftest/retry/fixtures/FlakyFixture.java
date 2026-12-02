package ru.vtb.selftest.retry.fixtures;

import org.testng.Assert;
import org.testng.annotations.Listeners;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;
import ru.vtb.core.common.listeners.TestNGListener;

/** Фикстура: тесты падают при первом вызове и проходят при повторе. */
@Listeners(TestNGListener.class)
public class FlakyFixture {

    @Test(groups = {Groups.BATM_ACC})
    public void ordinary() {
        if (RetryCounters.call("ordinary") == 1) {
            Assert.fail("первый вызов падает");
        }
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL})
    public void serial() {
        if (RetryCounters.call("serial") == 1) {
            Assert.fail("первый вызов падает");
        }
    }
}
