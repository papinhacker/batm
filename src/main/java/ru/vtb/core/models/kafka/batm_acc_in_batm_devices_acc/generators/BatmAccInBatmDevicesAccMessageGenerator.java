package ru.vtb.core.models.kafka.batm_acc_in_batm_devices_acc.generators;

import org.apache.commons.lang3.RandomStringUtils;
import ru.vtb.core.models.common.CommonModelHelper;
import ru.vtb.core.models.kafka.batm_acc_in_batm_devices_acc.AccountsItem;
import ru.vtb.core.models.kafka.batm_acc_in_batm_devices_acc.BatmAccInBatmDevicesAccRootMessage;
import ru.vtb.core.utils.AccountsHelper;
import ru.vtb.core.utils.DBHelper;

import java.util.List;

public class BatmAccInBatmDevicesAccMessageGenerator {

    /** валюты счетов УС; валюта счёта — та же, что в его номере (разряды 6–8) */
    public static final List<String> CURRENCIES = List.of("840", "810", "978");

    /**
     * @return сообщение о вводе УС в эксплуатацию (atmStatus = operating) со счетами во всех валютах {@link #CURRENCIES}
     */
    public static BatmAccInBatmDevicesAccRootMessage generate() {
        return BatmAccInBatmDevicesAccRootMessage.builder()
                .messageId(CommonModelHelper.generateRandomMessageId())
                .atmStatus("operating")
                .atmId(RandomStringUtils.insecure().nextNumeric(8))
                .atmType("atm")
                .absBaseBranch(DBHelper.Devices.getRandomFullAbsBranchCode())
                .accounts(CURRENCIES.stream()
                        .map(currency -> AccountsItem.builder()
                                .currency(currency)
                                .number(AccountsHelper.generateRandomAccountNumber(currency))
                                .build())
                        .toList())
                .build();
    }
}
