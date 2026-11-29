package org.campuslab.report.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.campuslab.report.config.SecurityConfig;
import org.campuslab.report.dto.CycleTimeResponse;
import org.campuslab.report.service.KpiReportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

/** Capa web de la reportería: rutas, rangos, códigos HTTP y seguridad. El servicio va mockeado. */
@WebMvcTest(ReportController.class)
@Import({SecurityConfig.class, ReportControllerTest.FakeJwtDecoderConfig.class})
class ReportControllerTest {

    /** La SecurityConfig exige un JwtDecoder; en estos tests la autenticación la inyecta jwt() directamente. */
    @TestConfiguration
    static class FakeJwtDecoderConfig {
        @Bean
        JwtDecoder jwtDecoder() {
            return token -> {
                throw new IllegalStateException("Los tests deben autenticarse con jwt()");
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private KpiReportService service;

    @Test
    void sinTokenSeResponde401() throws Exception {
        mockMvc.perform(get("/api/report/cycle-time")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void elTiempoDeCicloPorDefectoCubreLosUltimos7Dias() throws Exception {
        when(service.getCycleTime(7)).thenReturn(new CycleTimeResponse(7, 12, 2, 5, new BigDecimal("87.50"), new BigDecimal("240.00")));

        mockMvc.perform(get("/api/report/cycle-time").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days").value(7))
                .andExpect(jsonPath("$.returned").value(12))
                .andExpect(jsonPath("$.cancelled").value(2))
                .andExpect(jsonPath("$.inProgress").value(5))
                .andExpect(jsonPath("$.avgCycleMinutes").value(87.5))
                .andExpect(jsonPath("$.maxCycleMinutes").value(240.0));
    }

    @Test
    void admiteLosRangosDe24HorasYDe30Dias() throws Exception {
        when(service.getCycleTime(1)).thenReturn(new CycleTimeResponse(1, 0, 0, 0, null, null));
        when(service.getCycleTime(30)).thenReturn(new CycleTimeResponse(30, 0, 0, 0, null, null));

        mockMvc.perform(get("/api/report/cycle-time").param("range", "last24h").with(jwt()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.days").value(1)).andExpect(jsonPath("$.avgCycleMinutes").doesNotExist());
        mockMvc.perform(get("/api/report/cycle-time").param("range", "last30d").with(jwt()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.days").value(30));
        verify(service).getCycleTime(1);
        verify(service).getCycleTime(30);
    }

    @Test
    void unRangoDesconocidoEs400() throws Exception {
        mockMvc.perform(get("/api/report/cycle-time").param("range", "last5y").with(jwt()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
