package com.smartcattle.core_service.integration.geo;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ProvinceCatalogIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test void anonymousCanReadOfficial34ProvinceCatalog() throws Exception {
        mvc.perform(get("/provinces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(34)))
                .andExpect(jsonPath("$.data[0].code").value("01"))
                .andExpect(jsonPath("$.data[0].name").value("Thành phố Hà Nội"))
                .andExpect(header().string("Cache-Control", "max-age=86400, public"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provinces", Integer.class)).isEqualTo(34);
        assertThat(jdbc.queryForList("SELECT code || ' ' || name FROM provinces ORDER BY code", String.class))
                .containsExactly(
                        "01 Thành phố Hà Nội", "04 Tỉnh Cao Bằng", "08 Tỉnh Tuyên Quang",
                        "11 Tỉnh Điện Biên", "12 Tỉnh Lai Châu", "14 Tỉnh Sơn La",
                        "15 Tỉnh Lào Cai", "19 Tỉnh Thái Nguyên", "20 Tỉnh Lạng Sơn",
                        "22 Tỉnh Quảng Ninh", "24 Tỉnh Bắc Ninh", "25 Tỉnh Phú Thọ",
                        "31 Thành phố Hải Phòng", "33 Tỉnh Hưng Yên", "37 Tỉnh Ninh Bình",
                        "38 Tỉnh Thanh Hóa", "40 Tỉnh Nghệ An", "42 Tỉnh Hà Tĩnh",
                        "44 Tỉnh Quảng Trị", "46 Thành phố Huế", "48 Thành phố Đà Nẵng",
                        "51 Tỉnh Quảng Ngãi", "52 Tỉnh Gia Lai", "56 Tỉnh Khánh Hòa",
                        "66 Tỉnh Đắk Lắk", "68 Tỉnh Lâm Đồng", "75 Tỉnh Đồng Nai",
                        "79 Thành phố Hồ Chí Minh", "80 Tỉnh Tây Ninh", "82 Tỉnh Đồng Tháp",
                        "86 Tỉnh Vĩnh Long", "91 Tỉnh An Giang", "92 Thành phố Cần Thơ",
                        "96 Tỉnh Cà Mau");
        assertThat(jdbc.queryForObject("SELECT name FROM provinces WHERE code='15'", String.class))
                .isEqualTo("Tỉnh Lào Cai");
        assertThat(jdbc.queryForObject("SELECT name FROM provinces WHERE code='52'", String.class))
                .isEqualTo("Tỉnh Gia Lai");
    }
}
