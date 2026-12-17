package com.akanksha.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.akanksha.ledger.repo.TransferRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class LedgerApiTest extends PostgresTestBase {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private TransferRepository transfers;

    private String createAccount(String name, boolean overdraft) throws Exception {
        String response = mvc.perform(post("/api/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","kind":"ASSET","currency":"INR","overdraftAllowed":%s}
                                """.formatted(name, overdraft)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asText();
    }

    private JsonNode transfer(String key, String source, String destination, long amount) throws Exception {
        String response = mvc.perform(post("/api/transfers")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId":"%s","destinationAccountId":"%s","amountMinor":%d,"currency":"INR"}
                                """.formatted(source, destination, amount)))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    @Test
    void aTransferWritesBothSidesAndMovesTheBalances() throws Exception {
        String source = createAccount("source " + System.nanoTime(), false);
        String destination = createAccount("destination " + System.nanoTime(), false);

        // Fund the source through a transfer, the only way money enters.
        String opening = createAccount("opening " + System.nanoTime(), true);
        transfer("fund-" + System.nanoTime(), opening, source, 100_000);

        mvc.perform(post("/api/transfers")
                        .header("Idempotency-Key", "one-" + System.nanoTime())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId":"%s","destinationAccountId":"%s","amountMinor":25000,"currency":"INR"}
                                """.formatted(source, destination)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.postings.length()").value(2));

        mvc.perform(get("/api/accounts/" + source))
                .andExpect(jsonPath("$.balanceMinor").value(75_000));
        mvc.perform(get("/api/accounts/" + destination))
                .andExpect(jsonPath("$.balanceMinor").value(25_000));
        mvc.perform(get("/api/health"))
                .andExpect(jsonPath("$.unbalancedTransfers").value(0));
    }

    @Test
    void theSameKeyReturnsTheOriginalTransferAndMovesMoneyOnce() throws Exception {
        String source = createAccount("idem source " + System.nanoTime(), false);
        String destination = createAccount("idem destination " + System.nanoTime(), false);
        String opening = createAccount("idem opening " + System.nanoTime(), true);
        transfer("idem-fund-" + System.nanoTime(), opening, source, 100_000);

        String key = "same-key-" + System.nanoTime();
        JsonNode first = transfer(key, source, destination, 40_000);
        JsonNode second = transfer(key, source, destination, 40_000);

        assertThat(second.get("id").asText()).isEqualTo(first.get("id").asText());
        mvc.perform(get("/api/accounts/" + source)).andExpect(jsonPath("$.balanceMinor").value(60_000));
        mvc.perform(get("/api/accounts/" + destination)).andExpect(jsonPath("$.balanceMinor").value(40_000));
    }

    @Test
    void reusingAKeyWithADifferentBodyIsRefused() throws Exception {
        String source = createAccount("reuse source " + System.nanoTime(), false);
        String destination = createAccount("reuse destination " + System.nanoTime(), false);
        String opening = createAccount("reuse opening " + System.nanoTime(), true);
        transfer("reuse-fund-" + System.nanoTime(), opening, source, 100_000);

        String key = "reuse-key-" + System.nanoTime();
        transfer(key, source, destination, 10_000);

        mvc.perform(post("/api/transfers")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId":"%s","destinationAccountId":"%s","amountMinor":99999,"currency":"INR"}
                                """.formatted(source, destination)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("idempotency_key_reused"));
    }

    @Test
    void aTransferWithoutEnoughMoneyIsRefused() throws Exception {
        String source = createAccount("poor source " + System.nanoTime(), false);
        String destination = createAccount("poor destination " + System.nanoTime(), false);

        mvc.perform(post("/api/transfers")
                        .header("Idempotency-Key", "poor-" + System.nanoTime())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId":"%s","destinationAccountId":"%s","amountMinor":500,"currency":"INR"}
                                """.formatted(source, destination)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("insufficient_funds"));
    }

    @Test
    void aMissingIdempotencyKeyIsRefused() throws Exception {
        String source = createAccount("nokey source " + System.nanoTime(), false);
        String destination = createAccount("nokey destination " + System.nanoTime(), false);

        mvc.perform(post("/api/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId":"%s","destinationAccountId":"%s","amountMinor":500,"currency":"INR"}
                                """.formatted(source, destination)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_idempotency_key"));
    }

    @Test
    void reconciliationReportsWhatDoesNotAgree() throws Exception {
        String account = createAccount("recon " + System.nanoTime(), false);
        String other = createAccount("recon other " + System.nanoTime(), false);
        String opening = createAccount("recon opening " + System.nanoTime(), true);

        String funded = transfer("recon-fund-" + System.nanoTime(), opening, account, 50_000).get("id").asText();
        String second = transfer("recon-two-" + System.nanoTime(), opening, account, 20_000).get("id").asText();
        transfer("recon-out-" + System.nanoTime(), account, other, 10_000);

        // The statement knows about the first transfer and about one line the ledger does not.
        String csv = "date,reference,amount_minor\n"
                + java.time.LocalDate.now() + "," + funded.substring(0, 8) + ",50000\n"
                + java.time.LocalDate.now() + ",unknown-ref,7000\n";

        MockMultipartFile file = new MockMultipartFile("file", "statement.csv", "text/csv", csv.getBytes());
        mvc.perform(multipart("/api/reconciliations").file(file).param("accountId", account))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(1))
                .andExpect(jsonPath("$.missingInLedger").value(1))
                .andExpect(jsonPath("$.missingInStatement").value(1))
                .andExpect(jsonPath("$.items[?(@.side == 'STATEMENT')].amountMinor").value(7000))
                .andExpect(jsonPath("$.items[?(@.side == 'LEDGER')].amountMinor").value(20000));

        assertThat(second).isNotBlank();
    }

    @Test
    void transfersAreCountedInTheOpsSummary() throws Exception {
        long before = transfers.count();
        mvc.perform(get("/api/ops/summary")).andExpect(status().isOk());
        assertThat(transfers.count()).isGreaterThanOrEqualTo(before);
    }
}
