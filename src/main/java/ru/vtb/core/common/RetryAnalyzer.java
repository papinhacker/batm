package ru.vtb.core.common;

import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;

import java.util.Arrays;

/**
 * Повтор упавшего теста до -DretryOnFailCount раз (по умолчанию 0 — без повторов).
 * Тесты группы {@link Groups#SERIAL} не повторяются: они меняют общее состояние стенда.
 */
public class RetryAnalyzer implements IRetryAnalyzer {
    int counter = 0;
    int retryLimit = 0;

    @Override
    public boolean retry(ITestResult iTestResult) {
        if (isSerial(iTestResult.getMethod().getGroups())) {
            return false;
        }
        retryLimit = Integer.parseInt(System.getProperty("retryOnFailCount", "0"));
        if (counter < retryLimit) {
            ++counter;
            return true;
        }
        return false;
    }

    /**
     * @return группы теста содержат {@link Groups#SERIAL}
     */
    public static boolean isSerial(String[] groups) {
        return groups != null && Arrays.asList(groups).contains(Groups.SERIAL);
    }
}
