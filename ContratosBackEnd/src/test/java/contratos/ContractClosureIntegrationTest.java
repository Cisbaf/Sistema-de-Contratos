package contratos;

import com.jayway.jsonpath.JsonPath;
import contratos.api.dto.Notificacao.PlannedNotification;
import contratos.domain.AppUser;
import contratos.domain.AuditLog;
import contratos.domain.Contract;
import contratos.domain.ContractStatusHistory;
import contratos.domain.InterestEmailConfirmation;
import contratos.domain.Sector;
import contratos.domain.TechnicalOpinionEntry;
import contratos.domain.enums.ContractStatus;
import contratos.domain.enums.ContractStatusTrigger;
import contratos.domain.enums.PerfilUsuario;
import contratos.repository.AuditLogRepository;
import contratos.repository.ContractAttachmentRepository;
import contratos.repository.ContractRepository;
import contratos.repository.ContractStatusHistoryRepository;
import contratos.repository.GeneratedDocumentRepository;
import contratos.repository.InterestEmailConfirmationRepository;
import contratos.repository.LancamentoFinanceiroHistoricoRepository;
import contratos.repository.LancamentoFinanceiroRepository;
import contratos.repository.NotificationLogRepository;
import contratos.repository.SectorRepository;
import contratos.repository.TechnicalOpinionRepository;
import contratos.repository.UserRepository;
import contratos.security.JwtService;
import contratos.service.ContractStatusService;
import contratos.service.Notification.NotificationPlanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * ENC-10 — encerrar e reabrir contrato (pedido de 02/12/2026). Decisões de Gustavo: Admin e Controle Interno encerram,
 * com data e motivo; encerrado não edita, não renova e não recebe alerta, mas aceita lançamentos; só o Admin reabre.
 * Datas relativas a hoje (sem teste-relógio). JWT real, H2 isolado "contractclosuretest".
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:contractclosuretest;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class ContractClosureIntegrationTest {

    private static final DateTimeFormatter BR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final LocalDate HOJE = LocalDate.now();

    @Autowired WebApplicationContext context;
    @Autowired JwtService jwt;
    @Autowired UserRepository users;
    @Autowired SectorRepository sectors;
    @Autowired ContractRepository contracts;
    @Autowired ContractAttachmentRepository attachments;
    @Autowired ContractStatusHistoryRepository history;
    @Autowired InterestEmailConfirmationRepository interests;
    @Autowired TechnicalOpinionRepository opinions;
    @Autowired LancamentoFinanceiroRepository lancamentos;
    @Autowired LancamentoFinanceiroHistoricoRepository lancamentoHistorico;
    @Autowired GeneratedDocumentRepository documents;
    @Autowired NotificationLogRepository notificationLogs;
    @Autowired AuditLogRepository audit;
    @Autowired NotificationPlanner planner;
    @Autowired ContractStatusService statusService;
    @Autowired PlatformTransactionManager tm;

    MockMvc mvc;
    TransactionTemplate tx;
    AppUser admin;
    AppUser ci;
    AppUser fiscal;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
        tx = new TransactionTemplate(tm);

        audit.deleteAll();
        notificationLogs.deleteAll();
        documents.deleteAll();
        lancamentoHistorico.deleteAll();
        lancamentos.deleteAll();
        history.deleteAll();
        interests.deleteAll();
        opinions.deleteAll();
        attachments.deleteAll();
        contracts.deleteAll();
        users.deleteAll();
        sectors.deleteAll();

        Sector setor = sectors.save(new Sector("Setor Encerramento"));
        admin = users.save(user("admin.enc@test.local", "Admin Enc", setor, PerfilUsuario.ADMIN));
        ci = users.save(user("ci.enc@test.local", "CI Enc", setor, PerfilUsuario.CONTROLE_INTERNO));
        fiscal = users.save(user("fiscal.enc@test.local", "Fiscal Enc", setor, PerfilUsuario.FISCAL));
    }

    // ------------------------------------------------------------------ encerrar

    @Test
    void controleInternoEncerraComDataEMotivoEFicaTudoRegistrado() throws Exception {
        Long id = contrato("ENC-1", HOJE.plusYears(1));
        LocalDate data = HOJE.minusDays(3);

        MockHttpServletResponse res = encerrar(id, ci, data.toString(), "Fim da vigência sem renovação");

        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
        assertThat((String) JsonPath.read(corpo(res), "$.status")).isEqualTo("ENCERRADO");
        assertThat((String) JsonPath.read(corpo(res), "$.closedAt")).isEqualTo(data.toString());
        assertThat((String) JsonPath.read(corpo(res), "$.closingReason")).isEqualTo("Fim da vigência sem renovação");

        Contract c = contracts.findById(id).orElseThrow();
        assertThat(c.getStatus()).isEqualTo(ContractStatus.ENCERRADO);
        assertThat(c.getClosedAt()).isEqualTo(data);

        assertThat(linhas(id)).containsExactly(
                new Linha(ContractStatus.EM_VIGENCIA, ContractStatus.ENCERRADO, ContractStatusTrigger.CONTRACT_CLOSED, ci.getId()));

        AuditLog log = unicaAuditoria(id);
        assertThat(log.getSummary()).contains("ENC-1").contains("encerrado");
        assertThat(log.getDetails()).contains("Status: EM_VIGENCIA -> ENCERRADO")
                .contains("Encerrado em " + data.format(BR)).contains("Fim da vigência sem renovação");

        String lido = corpo(mvc.perform(get("/api/contracts/" + id).header("Authorization", bearer(admin))).andReturn().getResponse());
        assertThat((String) JsonPath.read(lido, "$.status")).isEqualTo("ENCERRADO");
    }

    @Test
    void adminTambemEncerraEDataDeHojeVale() throws Exception {
        Long id = contrato("ENC-2", HOJE.plusYears(1));

        assertThat(encerrar(id, admin, HOJE.toString(), "Rescisão").getStatus()).isEqualTo(200);
    }

    @Test
    void fiscalESemTokenNaoEncerram() throws Exception {
        Long id = contrato("ENC-3", HOJE.plusYears(1));

        assertThat(encerrar(id, fiscal, HOJE.toString(), "x").getStatus()).isEqualTo(403);
        assertThat(encerrar(id, null, HOJE.toString(), "x").getStatus()).isIn(401, 403);
        assertThat(contracts.findById(id).orElseThrow().getStatus()).isEqualTo(ContractStatus.EM_VIGENCIA);
    }

    @Test
    void dadosInvalidosRespondem400ENadaMuda() throws Exception {
        Long id = contrato("ENC-4", HOJE.plusYears(1));

        assertThat(encerrar(id, ci, HOJE.toString(), null).getStatus()).as("sem motivo").isEqualTo(400);
        assertThat(encerrar(id, ci, HOJE.toString(), "   ").getStatus()).as("motivo em branco").isEqualTo(400);
        assertThat(encerrar(id, ci, null, "Rescisão").getStatus()).as("sem data").isEqualTo(400);

        MockHttpServletResponse futura = encerrar(id, ci, HOJE.plusDays(1).toString(), "Rescisão");
        assertThat(futura.getStatus()).isEqualTo(400);
        assertThat(corpo(futura)).contains("depois de hoje");

        MockHttpServletResponse antesDoInicio = encerrar(id, ci, HOJE.minusYears(2).toString(), "Rescisão");
        assertThat(antesDoInicio.getStatus()).isEqualTo(400);
        assertThat(corpo(antesDoInicio)).contains("início da vigência");

        assertThat(contracts.findById(id).orElseThrow().getStatus()).isEqualTo(ContractStatus.EM_VIGENCIA);
        assertThat(linhas(id)).isEmpty();
        assertThat(audit.findAll()).isEmpty();
    }

    @Test
    void encerrarDeNovoResponde409() throws Exception {
        Long id = contrato("ENC-5", HOJE.plusYears(1));
        assertThat(encerrar(id, ci, HOJE.toString(), "Rescisão").getStatus()).isEqualTo(200);

        MockHttpServletResponse res = encerrar(id, ci, HOJE.toString(), "De novo");

        assertThat(res.getStatus()).isEqualTo(409);
        assertThat(corpo(res)).contains("já está encerrado");
    }

    @Test
    void encerrarComARenovacaoEmAndamentoApagaConfirmacoesEPareceres() throws Exception {
        Long id = contrato("ENC-6", HOJE.plusMonths(2));
        tx.executeWithoutResult(s -> {
            Contract c = contracts.findById(id).orElseThrow();
            c.updateStatusByDeadline(HOJE);
            c.markInterestEmailSent();
        });
        Contract c = contracts.findById(id).orElseThrow();
        interests.save(new InterestEmailConfirmation(c, fiscal, LocalDateTime.now()));
        opinions.save(new TechnicalOpinionEntry(c, fiscal, "parecer em andamento"));

        assertThat(encerrar(id, ci, HOJE.toString(), "Fornecedor não quis renovar").getStatus()).isEqualTo(200);

        assertThat(interests.findByContract_Id(id)).isEmpty();
        assertThat(opinions.findByContract_Id(id)).isEmpty();
        assertThat(unicaAuditoria(id).getDetails()).contains("Status: EMAIL_ENVIADO -> ENCERRADO");
    }

    // ------------------------------------------------------------------ o que fica travado e o que continua

    @Test
    void contratoEncerradoNaoPodeSerEditado() throws Exception {
        Long id = contrato("ENC-7", HOJE.plusYears(1));
        encerrar(id, ci, HOJE.toString(), "Rescisão");

        MockHttpServletResponse res = mvc.perform(put("/api/contracts/" + id).header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content(jsonContrato("ENC-7"))).andReturn().getResponse();

        assertThat(res.getStatus()).isEqualTo(409);
        assertThat(corpo(res)).contains("encerrado");
    }

    @Test
    void contratoEncerradoContinuaAceitandoLancamento() throws Exception {
        Long id = contrato("ENC-8", HOJE.plusYears(1));
        encerrar(id, ci, HOJE.toString(), "Rescisão");

        String nota = "{\"numeroProcesso\":\"PROC-1\",\"notaFiscal\":\"NF-ATRASADA\",\"parcela\":\"1\",\"competencia\":\""
                + HOJE.minusMonths(1).withDayOfMonth(1) + "\",\"valorNota\":100.00,\"observacoes\":null}";
        MockHttpServletResponse res = mvc.perform(post("/api/contracts/" + id + "/lancamentos")
                .header("Authorization", bearer(ci)).contentType(MediaType.APPLICATION_JSON).content(nota))
                .andReturn().getResponse();

        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(201);
    }

    @Test
    void alertasDeVencimentoIgnoramContratoEncerrado() throws Exception {
        Long aberto = contrato("ENC-9", HOJE.plusMonths(2));
        Long fechado = contrato("ENC-10", HOJE.plusMonths(2));
        encerrar(fechado, ci, HOJE.toString(), "Rescisão");

        List<Long> planejados = tx.execute(s -> planner.planAll(HOJE).stream()
                .map(PlannedNotification::contract).map(Contract::getId).toList());

        assertThat(planejados).contains(aberto).doesNotContain(fechado);
        java.util.Optional<PlannedNotification> doFechado =
                tx.execute(s -> planner.plan(contracts.findById(fechado).orElseThrow(), HOJE));
        assertThat(doFechado).isEmpty();
    }

    @Test
    void rotinaDiariaNaoTiraContratoDeEncerrado() throws Exception {
        Long id = contrato("ENC-11", HOJE.plusMonths(2));
        encerrar(id, ci, HOJE.toString(), "Rescisão");

        statusService.updateAllByDeadline(HOJE);

        assertThat(contracts.findById(id).orElseThrow().getStatus()).isEqualTo(ContractStatus.ENCERRADO);
    }

    // ------------------------------------------------------------------ reabrir

    @Test
    void adminReabreLongeDoFimEOContratoVoltaAVigenciaSemDataNemMotivo() throws Exception {
        Long id = contrato("ENC-12", HOJE.plusYears(1));
        encerrar(id, ci, HOJE.toString(), "Encerrado por engano");
        audit.deleteAll();

        MockHttpServletResponse res = reabrir(id, admin);

        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
        assertThat((String) JsonPath.read(corpo(res), "$.status")).isEqualTo("EM_VIGENCIA");
        Contract c = contracts.findById(id).orElseThrow();
        assertThat(c.getClosedAt()).isNull();
        assertThat(c.getClosingReason()).isNull();
        assertThat(linhas(id)).extracting(Linha::gatilho)
                .containsExactly(ContractStatusTrigger.CONTRACT_CLOSED, ContractStatusTrigger.CONTRACT_REOPENED);
        assertThat(unicaAuditoria(id).getDetails()).contains("Status: ENCERRADO -> EM_VIGENCIA")
                .contains("Encerrado por engano");
    }

    @Test
    void reabrirPertoDoFimVaiDiretoParaAguardandoEmail() throws Exception {
        Long id = contrato("ENC-13", HOJE.plusMonths(2));
        encerrar(id, ci, HOJE.toString(), "Por engano");

        MockHttpServletResponse res = reabrir(id, admin);

        assertThat((String) JsonPath.read(corpo(res), "$.status")).isEqualTo("AGUARDANDO_EMAIL_INTERESSE");
        assertThat(linhas(id)).extracting(Linha::gatilho).containsExactly(
                ContractStatusTrigger.CONTRACT_CLOSED, ContractStatusTrigger.CONTRACT_REOPENED, ContractStatusTrigger.DEADLINE);
    }

    @Test
    void soOAdminReabreESoContratoEncerrado() throws Exception {
        Long id = contrato("ENC-14", HOJE.plusYears(1));

        assertThat(reabrir(id, admin).getStatus()).as("não encerrado").isEqualTo(409);

        encerrar(id, ci, HOJE.toString(), "Rescisão");
        assertThat(reabrir(id, ci).getStatus()).isEqualTo(403);
        assertThat(reabrir(id, fiscal).getStatus()).isEqualTo(403);
        assertThat(contracts.findById(id).orElseThrow().getStatus()).isEqualTo(ContractStatus.ENCERRADO);
    }

    // ------------------------------------------------------------------ apoio

    record Linha(ContractStatus antes, ContractStatus depois, ContractStatusTrigger gatilho, Long quem) {}

    private List<Linha> linhas(Long contractId) {
        List<Linha> result = new ArrayList<>();
        tx.executeWithoutResult(s -> history.findAll().stream()
                .filter(h -> h.getContract().getId().equals(contractId))
                .sorted((a, b) -> a.getId().compareTo(b.getId()))
                .forEach((ContractStatusHistory h) -> result.add(new Linha(h.getPreviousStatus(), h.getNewStatus(),
                        h.getStatusTrigger(), h.getChangedBy() == null ? null : h.getChangedBy().getId()))));
        return result;
    }

    private AuditLog unicaAuditoria(Long contractId) {
        List<AuditLog> logs = audit.findAll().stream().filter(a -> contractId.equals(a.getContractId())).toList();
        assertThat(logs).hasSize(1);
        return logs.get(0);
    }

    private Long contrato(String numero, LocalDate fim) {
        Contract c = new Contract();
        c.update(numero, "PROC", "Objeto", "Empresa Ltda", "11222333000181", new BigDecimal("12000.00"),
                new BigDecimal("1000.00"), HOJE.minusYears(1), fim, null, null,
                new LinkedHashSet<>(List.of(fiscal)), "SEI-ENC", null);
        return contracts.save(c).getId();
    }

    private MockHttpServletResponse encerrar(Long id, AppUser quem, String data, String motivo) throws Exception {
        String body = "{\"closedAt\":" + (data == null ? "null" : "\"" + data + "\"")
                + ",\"reason\":" + (motivo == null ? "null" : "\"" + motivo + "\"") + "}";
        var req = post("/api/contracts/" + id + "/close").contentType(MediaType.APPLICATION_JSON).content(body);
        if (quem != null) req.header("Authorization", bearer(quem));
        return mvc.perform(req).andReturn().getResponse();
    }

    private MockHttpServletResponse reabrir(Long id, AppUser quem) throws Exception {
        return mvc.perform(post("/api/contracts/" + id + "/reopen").header("Authorization", bearer(quem)))
                .andReturn().getResponse();
    }

    private String jsonContrato(String numero) {
        return """
                {"numberContract":"%s","numberProcess":"PROC","object":"Objeto","company":"Empresa Ltda",
                 "cnpj":"11222333000181","valueGlobal":12000.00,"valueMensal":1000.00,
                 "startDate":"%s","endDate":"%s","fiscalIds":[%d],"seiProcessNumber":"SEI-ENC"}
                """.formatted(numero, HOJE.minusYears(1), HOJE.plusYears(1), fiscal.getId());
    }

    private static String corpo(MockHttpServletResponse res) throws Exception {
        return res.getContentAsString(StandardCharsets.UTF_8);
    }

    private String bearer(AppUser quem) {
        return "Bearer " + jwt.generate(quem.getUsername(), quem.getName());
    }

    private static AppUser user(String email, String name, Sector sector, PerfilUsuario perfil) {
        return new AppUser(email, "{noop}senha-irrelevante", name, email, null, sector, perfil);
    }
}
