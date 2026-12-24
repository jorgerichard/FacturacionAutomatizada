package com.businessflow.dtelab;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"businessflow.dte.provider=fixture", "businessflow.dte.store=memory"})
@AutoConfigureMockMvc
class FixtureDteHttpTest {
    private static final String PATH = "/internal/dte/mock/submissions";
    @Autowired MockMvc mvc;

    @Test
    void supportHealthSubmitInspectAndExactHttpReplay() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("fixture"))
                .andExpect(jsonPath("$.externalConnectivity").value("DISABLED"));
        String reference = "BF-FIXTURE-INVOICE01";
        mvc.perform(get(PATH + "/" + reference)).andExpect(status().isNotFound());
        String body = """
                {"invoiceReference":"BF-FIXTURE-INVOICE01","fixtureOnly":true}
                """;
        var first = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceReference").value(reference))
                .andExpect(jsonPath("$.status").value("SIMULADO"))
                .andExpect(jsonPath("$.officialDocument").value(false)).andReturn();
        var again = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        var fetched = mvc.perform(get(PATH + "/" + reference)).andExpect(status().isOk()).andReturn();
        assertThat(again.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(fetched.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
    }

    @Test
    void rejectRealLookingReferencesImplicitFlagsAndExtraFieldsWithoutStoringAnything() throws Exception {
        for (String body : new String[]{
                "{\"invoiceReference\":\"12345\",\"fixtureOnly\":true}",
                "{\"invoiceReference\":\"BF-FIXTURE-REJECT\",\"fixtureOnly\":false}",
                "{\"invoiceReference\":\"BF-FIXTURE-REJECT\",\"fixtureOnly\":\"true\"}",
                "{\"invoiceReference\":\"BF-FIXTURE-REJECT\"}",
                "{\"invoiceReference\":\"BF-FIXTURE-REJECT\",\"fixtureOnly\":false,\"fixtureOnly\":true}",
                "{\"invoiceReference\":\"BF-FIXTURE-REJECT\",\"fixtureOnly\":true,\"customer\":\"not allowed\"}"
        }) {
            mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get(PATH + "/BF-FIXTURE-REJECT")).andExpect(status().isNotFound());
        mvc.perform(get(PATH + "/12345")).andExpect(status().isBadRequest());
    }
}
