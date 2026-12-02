package ru.vtb.core.data.static_data.dto;

import ru.vtb.core.utils.Dates;

import java.time.ZonedDateTime;

/**
 * Даты транзакций B2L (вынесено из TransactionDto, чтобы проверять офлайн: TransactionDto при загрузке класса
 * читает БД).
 */
public final class TransactionDates {

    private TransactionDates() {
    }

    /**
     * @return срок действия карты "yyMM": now + months месяцев
     */
    public static String cardExpirationDate(ZonedDateTime now, int months) {
        return Dates.formatter("yyMM").format(now.plusMonths(months));
    }
}
