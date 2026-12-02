package ru.vtb.selftest;

import org.testng.annotations.Test;
import ru.vtb.b2l.Templates;
import ru.vtb.b2l.TransactionDto;
import ru.vtb.core.utils.B2LHelper;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;

/**
 * B2L-файл тестов: только записи транзакций (без строки "9999"), читается целиком, включая последнюю транзакцию.
 */
public class B2LFileTest {

    /** Удаляет файл и его уникальный каталог (tempFiles/b2lFiles/b2l-…) */
    private static void delete(File file) throws Exception {
        Files.deleteIfExists(file.toPath());
        Files.deleteIfExists(file.toPath().getParent());
    }

    private static List<List<String>> lines(List<TransactionDto> transactions) {
        return transactions.stream().map(TransactionDto::getAllInitializedLines).toList();
    }

    @Test(groups = {"selftest"}, description = "Файл без '9999': в нём только строки транзакций, читаются все")
    public void generatedFileHasOnlyTransactionsAndIsReadCompletely() throws Exception {
        TransactionDto withdraw = Templates.withdraw();
        List<TransactionDto> written = List.of(Templates.cashIn(), withdraw,
                Templates.copyTransactionData(withdraw, Templates.withdrawReversed()), Templates.cashIn());

        File file = B2LHelper.generateBase2LikeFile("298cto01.001", written);

        List<String> expected = new ArrayList<>();
        written.forEach(t -> expected.addAll(t.getAllInitializedLines()));
        assertEquals(Files.readAllLines(file.toPath()), expected);
        assertFalse(Files.readString(file.toPath()).contains("9999"));
        assertEquals(lines(B2LHelper.getBase2LikeTransactionsFromFile(file.getPath())), lines(written));
        delete(file);
    }

    @Test(groups = {"selftest"}, description = "Одна транзакция в файле не теряется")
    public void singleTransactionFile() throws Exception {
        List<TransactionDto> written = List.of(Templates.withdraw());
        File file = B2LHelper.generateBase2LikeFile("CORP_038cto01.001", written);

        assertEquals(lines(B2LHelper.getBase2LikeTransactionsFromFile(file.getPath())), lines(written));
        delete(file);
    }
}
