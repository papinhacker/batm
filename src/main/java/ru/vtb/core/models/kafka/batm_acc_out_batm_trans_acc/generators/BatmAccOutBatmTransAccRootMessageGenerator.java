package ru.vtb.core.models.kafka.batm_acc_out_batm_trans_acc.generators;

import ru.vtb.core.models.kafka.batm_acc_in_batm_devices_acc.AccountsItem;
import ru.vtb.core.models.kafka.batm_acc_in_batm_devices_acc.BatmAccInBatmDevicesAccRootMessage;
import ru.vtb.core.models.kafka.batm_acc_out_batm_trans_acc.BatmAccOutBatmTransAccRootMessage;
import ru.vtb.core.utils.DBHelper;

public class BatmAccOutBatmTransAccRootMessageGenerator {

    /**
     * @return ожидаемое сообщение об отгрузке счёта account из сообщения original
     */
    public static BatmAccOutBatmTransAccRootMessage convertFromBatmAccInBatmDevicesAccRootMessage
            (BatmAccInBatmDevicesAccRootMessage original, AccountsItem account) {
        return BatmAccOutBatmTransAccRootMessage.builder()
                .messageId(original.getMessageId())
                .atmId(original.getAtmId())
                .branchCode(DBHelper.TransAgrSrv.getBranchCodeByAbsBaseBranch(original.getAbsBaseBranch()))
                .account(account.getNumber())
                .currency(account.getCurrency())
                .deviceType(original.getAtmType())
                .build();
    }
}
