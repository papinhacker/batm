package ru.vtb.core.utils;

import ru.vtb.b2l.B2LFileNames;
import ru.vtb.b2l.B2LMask;
import ru.vtb.b2l.Base2LikeReader;
import ru.vtb.b2l.Base2LikeWriter;
import ru.vtb.b2l.GenerationContext;
import ru.vtb.b2l.Templates;
import ru.vtb.b2l.TransactionDto;

import java.io.File;
import java.nio.file.Path;
import java.util.*;

import static ru.vtb.core.common.EnvConstants.FILE_SEPARATOR;
import static ru.vtb.core.common.EnvConstants.TEMP_FILES_FOLDER;

/**
 * B2L-файлы для тестов: генерация и разбор — библиотека b2llib, данные стенда — {@link B2LContext}.
 */
public class B2LHelper {

    /** Подкаталог TEMP_FILES_FOLDER для сгенерированных B2L-файлов */
    public static final String B2L_FILES_FOLDER = "b2lFiles";

    private static final B2LFileNameRegistry ISSUED_FILE_NAMES = new B2LFileNameRegistry();

    /**
     * @return транзакции файла по порядку (правило разбора — {@link Base2LikeReader})
     */
    public static List<TransactionDto> getBase2LikeTransactionsFromFile(String path) {
        return Base2LikeReader.read(Path.of(path));
    }

    public static File generateBase2LikeFile(String path, Map<String, String> data, int... count) {
        List<TransactionDto> transactions = generateBase2LikeTransactions(data, count.length > 0 ? count[0] : 1);
        return generateBase2LikeFile(path, transactions);
    }

    public static File generateBase2LikeFile(String filename, TransactionDto transaction) {
        return generateBase2LikeFile(filename, List.of(transaction));
    }

    /**
     * @return файл с именем filename в своём каталоге на каждый вызов (tempFiles/b2lFiles/b2l-…/filename):
     * параллельные тесты с одинаковым именем файла не перетирают друг друга. В файле только записи транзакций
     * ({@link Base2LikeWriter.Format#PLAIN})
     */
    public static File generateBase2LikeFile(String filename, List<TransactionDto> transactions) {
        Path path = FileHelper.createUniqueDirectory(TEMP_FILES_FOLDER + FILE_SEPARATOR + B2L_FILES_FOLDER, "b2l-")
                .resolve(filename);
        return Base2LikeWriter.write(path, transactions, Base2LikeWriter.Format.PLAIN).toFile();
    }

    private static List<TransactionDto> generateBase2LikeTransactions(Map<String, String> data, int count) {
        List<TransactionDto> transactions = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            transactions.add(getNewCashInTransactionReference(data));
        }
        return transactions;
    }

    /**
     * Имя B2L-файла: маска + префикс (01–05, 21–25) + "." + случайный день года из [001, сегодня].
     * В пределах прогона одно имя не выдаётся дважды ({@link B2LFileNameRegistry}): сервис игнорирует файл с уже
     * загружавшимся именем. Нет свободных имён у маски — IllegalStateException.
     *
     * @param postfix явный хвост имени (вместо префикса и дня); такое имя тоже регистрируется, повтор — ошибка
     */
    public static String generateBase2LikeFileName(B2LMask mask, String... postfix) {
        if (postfix.length > 0) {
            String name = mask.getName().concat(postfix[0]);
            ISSUED_FILE_NAMES.register(name);
            return name;
        }
        int today = Dates.now().getDayOfYear();
        int pickedDay = Integer.parseInt(CommonHelper.getNumericDayOfYearBeforeCurrentDate());
        return ISSUED_FILE_NAMES.next(mask.getName(), pickedDay, today);
    }

    /**
     * @return реестр имён, выданных в прогоне (сброс — только в офлайн-тестах)
     */
    public static B2LFileNameRegistry issuedFileNames() {
        return ISSUED_FILE_NAMES;
    }

    public static String substringFileMask(String b2lFilename) {
        return B2LFileNames.substringFileMask(b2lFilename);
    }

    @Deprecated(forRemoval = true)
    public static TransactionDto getNewPurchaseByCashTransactionReference() {
        TransactionDto dto = new TransactionDto();
        dto.setZeroLine("0620AAAAAAAAAAAAAAAA000   78888841292900000173488100618511018000000300000643000000100000643VTB Bank                 Moskva       RU 490000000     1009N2082325 0 0100000");
        dto.setFirstLine("0621            000000 2200244602296863                                         VB24           151190  000000000000  000000  0 9                             000000000  ");
        dto.setThirdLine("0623            BBAT=GA;F103=402684;F111.2=429267012699;F111.4=42926;                                                                                                   ");
        dto.setFifthLine("0625               000000100000643          0000 000000000000                              000000000000000 0000000000000000000000000000              0000000000000000   ");
        dto.setEighthLine("0628202410181206174292670126992407090151190  VB24           16    q 888884      8032Altufevskoe shosse 1          127562    206                    00000000             ");
        return dto;
    }

    @Deprecated(forRemoval = true)
    public static TransactionDto getNewPurchaseByCashReversedTransactionReference() {
        TransactionDto dto = new TransactionDto();
        dto.setZeroLine("2620AAAAAAAAAAAAAAAA000   78888841292900000173488100618511018000000300000643000000100000643VTB Bank                 Moskva       RU 490000000     1009N2082325 0 0100000");
        dto.setFirstLine("2621            000000 2200244602296863                                         VB24           151190  000000000000  000000  0 9                             000000000  ");
        dto.setThirdLine("2623            BBAT=GA;F103=402684;F111.2=429267012699;F111.4=42926;                                                                                                         ");
        dto.setFifthLine("2625               000000100000643          0000 000000000000                              000000000000000 0000000000000000000000000000              0000000000000000   ");
        dto.setEighthLine("2628202410181206174292670126992407090151190  VB24           16    q 888884      8032Altufevskoe shosse 1          127562    206                    00000000             ");
        return dto;
    }

    public static TransactionDto getNewCashInTransactionReference(Map<String, String> data) {
        GenerationContext context = B2LContext.get();
        return Templates.cashIn().generateRandomData(context).setSpecificData(data, context);
    }

    public static TransactionDto getNewCashInReversedTransactionReference(Map<String, String> data) {
        GenerationContext context = B2LContext.get();
        return Templates.cashInReversed().generateRandomData(context).setSpecificData(data, context);
    }

    public static TransactionDto getNewWithdrawTransactionReference(Map<String, String> data) {
        GenerationContext context = B2LContext.get();
        return Templates.withdraw().generateRandomData(context).setSpecificData(data, context);
    }

    public static TransactionDto getNewWithdrawReversedTransactionReference(Map<String, String> data) {
        GenerationContext context = B2LContext.get();
        return Templates.withdrawReversed().generateRandomData(context).setSpecificData(data, context);
    }

    public static TransactionDto getNewSelfCollectionCashInTransactionReference(Map<String, String> data) {
        GenerationContext context = B2LContext.get();
        return Templates.selfCollectionCashIn().setSpecificData(data, context).addSelfCollectionAttributes(context.clock());
    }

    public static String convertB2lFileNameToUfx(String b2l) {
        return B2LFileNames.toUfx(b2l, Dates.clock());
    }

    public static String convertB2lFileNameToJsonUfx(String b2l) {
        return B2LFileNames.toJsonUfx(b2l, Dates.clock());
    }

    public static TransactionDto copyTransactionData(TransactionDto from, TransactionDto to) {
        return Templates.copyTransactionData(from, to);
    }

    public static List<TransactionDto> getBundleOfWithdrawalAndWithdrawalReversedTransactions(Map<String, String> data) {
        TransactionDto withdrawTransaction = B2LHelper.getNewWithdrawTransactionReference(data);
        TransactionDto withdrawReversedTransaction = B2LHelper.getNewWithdrawReversedTransactionReference(data);
        B2LHelper.copyTransactionData(withdrawTransaction, withdrawReversedTransaction);
        return List.of(withdrawTransaction, withdrawReversedTransaction);
    }

    public static List<TransactionDto> getBundleOfCashInAndCashInReversedTransactions(Map<String, String> data) {
        TransactionDto cashInTransaction = B2LHelper.getNewCashInTransactionReference(data);
        TransactionDto cashInReversedTransaction = B2LHelper.getNewCashInReversedTransactionReference(data);
        B2LHelper.copyTransactionData(cashInTransaction, cashInReversedTransaction);
        return List.of(cashInTransaction, cashInReversedTransaction);
    }

    public static List<TransactionDto> getBundleOfWithdrawalAndWithdrawalReversedAndCashInTransactions(Map<String, String> data) {
        List<TransactionDto> trans = new ArrayList<>(B2LHelper.getBundleOfWithdrawalAndWithdrawalReversedTransactions(data));
        trans.add(B2LHelper.getNewCashInTransactionReference(data));
        return trans;
    }

    public static List<TransactionDto> getAllTransactionTypes(Map<String, String> data) {
        var cashIn = new ArrayList<>(getBundleOfCashInAndCashInReversedTransactions(data));
        var withdraw = new ArrayList<>(getBundleOfWithdrawalAndWithdrawalReversedTransactions(data));
        cashIn.addAll(withdraw);
        return cashIn;
    }
}
