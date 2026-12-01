package ru.vtb.selftest;

import org.testng.annotations.Test;
import ru.vtb.tools.PrepareEnvironmentTool;

import java.util.List;

import static org.testng.Assert.*;

/**
 * PrepareEnvironmentTool: разбор аргументов (без обращения к БД).
 */
public class PrepareEnvironmentToolTest {

    @Test(groups = {"selftest"}, description = "Те же три действия, что были в PrepareEnvironment.xml")
    public void actions() {
        assertEquals(PrepareEnvironmentTool.actionNames(),
                List.of("updateOperday", "updateZodStartTime", "truncateTransactionsInRouteS3"));
    }

    @Test(groups = {"selftest"}, description = "Нет действий или неизвестное действие — ошибка со списком допустимых, до обращения к БД")
    public void badArguments() {
        IllegalArgumentException none = expectThrows(IllegalArgumentException.class, PrepareEnvironmentTool::main);
        assertTrue(none.getMessage().startsWith("Не заданы действия. Допустимые: [updateOperday"), none.getMessage());
        IllegalArgumentException unknown = expectThrows(IllegalArgumentException.class,
                () -> PrepareEnvironmentTool.main("updateOperday", "dropEverything"));
        assertTrue(unknown.getMessage().startsWith("Неизвестное действие 'dropEverything'"), unknown.getMessage());
    }
}
