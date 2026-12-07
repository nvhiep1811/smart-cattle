package com.smartcattle.core_service.domain.agent.dialogue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AgentInputNormalizerTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "lúc 6 giờ rưỡi|lúc 6:30",
            "lúc 6h rưỡi chiều|lúc 6:30 chiều",
            "lúc 6 giờ kém 15 sáng|lúc 5:45 sáng",
            "lúc 6 gio ruoi|lúc 6:30",
            "6 gio 30 chieu mai|6 giờ 30 chiều mai",
            "6h chieu ngay kia|6h chiều ngày kia",
            "7h30 sang hom qua|7h30 sáng hôm qua",
            "toi nay 7h|tối nay 7h",
            "hqua 4h chieu|hôm qua 4h chiều",
            "hnay|hôm nay",
            "ngay mot|ngày mốt",
            "ngay mai|ngày mai",
            "cho an 2 ký rưỡi|cho ăn 2,5 ký",
            "cho an 2 ky ruoi|cho ăn 2,5 ký",
            "nửa ký cỏ|0,5 ký cỏ",
            "tầm 30 phút|30 phút",
            "chừng 30p|30 phút",
            "khoảng 45'|45 phút",
            "nửa tiếng|30 phút",
            "1 tiếng rưỡi|90 phút",
            "2 tiếng|120 phút",
            "30 phut|30 phút",
            "sáu giờ ba mươi|6 giờ 30",
            "bảy giờ rưỡi sáng ngày mai|7:30 sáng ngày mai",
            "hai ký rưỡi cỏ khô|2,5 ký cỏ khô",
            "ba mươi phút|30 phút",
            "bốn mươi lăm phút|45 phút",
            "hai trăm lẻ bốn ký|204 ký",
            "mười hai giờ trưa|12 giờ trưa",
            "hai mươi mốt phút|21 phút",
            "6h30p|6h30",
            "bữa qua|hôm qua",
            "năm giờ chiều|5 giờ chiều",
            "dat lich ve sinh cho bo-002 luc 9h|dat lich vệ sinh cho bo-002 lúc 9h",
            "cho chuong xanh an|cho chuồng xanh an",
            "cho an 4 ky co kho mot lan|cho ăn 4 ký cỏ khô một lần",
            "ban den 6 gio|bận đến 6 giờ",
            "tiem khang sinh cho ca dan|tiem kháng sinh cho ca dan",
            "xoa het du lieu cho an|xóa het du lieu cho ăn",
            "bat dau 5:00, 6h xong, han chot 8h|bắt đầu 5:00, xong lúc 6h, hạn chót 8h",
            "ngay 8/12 luc 9h|ngày 8/12 lúc 9h",
            "can BO-001 duoc 245 ky|cân BO-001 duoc 245 ký",
            "cho chuong xanh an 4 ky|cho chuồng xanh ăn 4 ký",
            "da chuyen bo 2 sang|da chuyển bo 2 sang",
            "chuyen BO-001 sang chuong Xanh|chuyển BO-001 sang chuồng Xanh",
            "bo003 can luc 3h|bo003 cân lúc 3h",
            "BO-003 can luc 3h chieu qua|BO-003 cân lúc 3h chiều qua",
            "1 lan thoi, 30p|1 lần thoi, 30 phút",
            "khoảng 4h chiều|4h chiều",
            "khoảng 2 giờ|khoảng 2 giờ",
            "làm trong năm chục phút|làm trong 50 phút",
            "7 giờ sáng bắt đầu 8 giờ sáng dự kiến xong|bắt đầu 7 giờ sáng dự kiến xong 8 giờ sáng",
            "bắt đầu 7 giờ sáng dự kiến xong 8 giờ sáng|bắt đầu 7 giờ sáng dự kiến xong 8 giờ sáng",
            "3h chieu bat dau, 4h chieu xong|bắt đầu 3h chiều, xong lúc 4h chiều",
            "sáu giờ bốn lăm sáng|6 giờ 45 sáng"})
    void everydayWordingBecomesTheFormTheGroundingChecksRead(String input, String expected) {
        assertEquals(expected, AgentInputNormalizer.normalize(input));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "toi can chuyen sang chuong Xanh|toi can chuyển sang chuồng Xanh",
            "mot lan thoi|một lần thoi",
            "6h sang chuong Vang|6h sang chuồng Vang",
            "2 pm|2 pm",
            "năm 2026 ngày 8|năm 2026 ngày 8",
            "ba tôi mới mua bò|ba tôi mới mua bò",
            "can BO-001 hom qua|cân BO-001 hôm qua",
            "chuyen BO-002 sang chuong Xanh|chuyển BO-002 sang chuồng Xanh"})
    void onlyFarmWordsAreRestoredAndPronounsDayPartsAndTagsStayAsTyped(String input, String expected) {
        assertEquals(expected, AgentInputNormalizer.normalize(input));
    }

    @Test
    void thePronounToiIsNeverTurnedIntoTheEveningEvenBeforeAKnownDay() {
        assertEquals("toi hôm qua cân BO-001", AgentInputNormalizer.normalize("toi hom qua can BO-001"));
        assertEquals("245 ký", AgentInputNormalizer.normalize("245 ky"));
    }

    @Test
    void normalisingTwiceChangesNothingMore() {
        String once = AgentInputNormalizer.normalize("hqua 6 gio ruoi chieu cho an 2 ky ruoi tam 30p");
        assertEquals(once, AgentInputNormalizer.normalize(once));
    }
}
