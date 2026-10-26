package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;

import com.smartcattle.core_service.common.exception.AppException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentActionProposalInputTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ActionPayloadCodec input = new ActionPayloadCodec(json);

    @Test
    void unknownToolAndUnknownFieldRejected() {
        assertThatThrownBy(() -> input.parseStored("payment.charge", json.readTree("{}")))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> input.parseStored("work_task.create",
                json.readTree("{\"title\":\"Check fence\",\"arbitraryMethod\":\"delete\"}")))
                .isInstanceOf(AppException.class);
    }

    @Test
    void knownWorkPayloadGetsTypedCommand() {
        var command = input.parseStored("work_task.create", json.readTree("""
                {"title":"Check fence","scheduledAt":"2026-09-29T09:00:00",
                 "dueAt":"2026-09-29T10:00:00","priority":"NORMAL"}
                """));
        assertThat(command).isInstanceOf(BusinessActionCommand.WorkTask.class);
        assertThat(((BusinessActionCommand.WorkTask) command).payload().title()).isEqualTo("Check fence");
    }

    @Test
    void eachAllowedToolHasItsOwnTypedPayload() {
        String id = "11111111-1111-1111-1111-111111111111";
        assertThat(input.parseStored("care_schedule.create", json.readTree("""
                {"cattleId":"%s","taskContent":"Check","scheduledAt":"2026-09-29T09:00:00","priority":"NORMAL"}
                """.formatted(id)))).isInstanceOf(BusinessActionCommand.CareSchedule.class);
        assertThat(input.parseStored("feeding_schedule.create", json.readTree("""
                {"barnId":"%s","feedTypeId":"%s","plannedQuantity":5,
                 "scheduledTime":"09:00:00","startDate":"2026-09-29","frequency":"DAILY"}
                """.formatted(id, id)))).isInstanceOf(BusinessActionCommand.FeedingSchedule.class);
        assertThat(input.parseStored("vaccination_schedule.create", json.readTree("""
                {"targetScope":"CATTLE","cattleIds":["%s"],"vaccineName":"Test vaccine",
                 "preventedDisease":"Test","plannedDosage":"1 ml","scheduledDate":"2026-09-29"}
                """.formatted(id)))).isInstanceOf(BusinessActionCommand.VaccinationSchedule.class);
        assertThat(input.parseStored("sale_plan.create", json.readTree("""
                {"name":"Plan","expectedSaleDate":"2026-09-29",
                 "items":[{"cattleId":"%s","preparationStatus":"PLANNED"}]}
                """.formatted(id)))).isInstanceOf(BusinessActionCommand.SalePlan.class);
        assertThat(input.parseStored("feeding_log.create", json.readTree("""
                {"barnId":"%s","feedTypeId":"%s","actualQuantity":5,"fedAt":"2026-09-28T09:00:00"}
                """.formatted(id, id)))).isInstanceOf(BusinessActionCommand.FeedingLog.class);
        assertThat(input.parseStored("care_record.create", json.readTree("""
                {"cattleId":"%s","performedAt":"2026-09-28T09:00:00","content":"Checked","result":"Normal"}
                """.formatted(id)))).isInstanceOf(BusinessActionCommand.CareRecord.class);
        assertThat(input.parseStored("vaccination_record.create", json.readTree("""
                {"cattleId":"%s","vaccineName":"Test vaccine","dosage":"1 ml",
                 "vaccinatedAt":"2026-09-28T09:00:00"}
                """.formatted(id)))).isInstanceOf(BusinessActionCommand.VaccinationRecord.class);
        assertThatThrownBy(() -> input.parseStored("sale_plan.create", json.readTree("""
                {"name":"Plan","expectedSaleDate":"2026-09-29",
                 "items":[{"cattleId":"%s","preparationStatus":"PLANNED","executePayment":true}]}
                """.formatted(id)))).isInstanceOf(AppException.class);
    }
}
