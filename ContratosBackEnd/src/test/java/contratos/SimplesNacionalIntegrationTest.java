package contratos;

import com.jayway.jsonpath.JsonPath;
import contratos.domain.AppUser;
import contratos.domain.AuditLog;
import contratos.domain.Contract;
import contratos.domain.DocumentTemplate;
import contratos.domain.LancamentoFinanceiro;
import contratos.domain.Sector;
import contratos.domain.enums.AuditAction;
import contratos.domain.enums.DocumentTemplateType;
import contratos.domain.enums.PerfilUsuario;
import contratos.repository.AuditLogRepository;
import contratos.repository.ContractAttachmentRepository;
import contratos.repository.ContractRepository;
import contratos.repository.ContractStatusHistoryRepository;
import contratos.repository.DocumentTemplateRepository;
import contratos.repository.GeneratedDocumentRepository;
import contratos.repository.InterestEmailConfirmationRepository;
import contratos.repository.LancamentoFinanceiroHistoricoRepository;
import contratos.repository.LancamentoFinanceiroRepository;
import contratos.repository.SectorRepository;
import contratos.repository.TechnicalOpinionRepository;
import contratos.repository.UserRepository;
import contratos.security.JwtService;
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
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Campo "optante pelo Simples Nacional" do contrato (pedido de 02/12/2026): sim/não, contratos antigos e requisições
 * sem o campo valem "não", entra na auditoria da edição e vira a variável {{simples_nacional}} do ateste.
 * JWT real, H2 isolado "simplesnacionaltest".
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:simplesnacionaltest;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class SimplesNacionalIntegrationTest {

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
    @Autowired DocumentTemplateRepository templates;
    @Autowired AuditLogRepository audit;

    MockMvc mvc;
    AppUser admin;
    AppUser fiscal;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();

        audit.deleteAll();
        documents.deleteAll();
        lancamentoHistorico.deleteAll();
        lancamentos.deleteAll();
        history.deleteAll();
        interests.deleteAll();
        opinions.deleteAll();
        attachments.deleteAll();
        contracts.deleteAll();
        templates.deleteAll();
        users.deleteAll();
        sectors.deleteAll();

        Sector setor = sectors.save(new Sector("Setor Simples"));
        admin = users.save(new AppUser("admin.sn@test.local", "{noop}x", "Admin SN", "admin.sn@test.local",
                null, setor, PerfilUsuario.ADMIN));
        fiscal = users.save(new AppUser("fiscal.sn@test.local", "{noop}x", "Fiscal SN", "fiscal.sn@test.local",
                null, setor, PerfilUsuario.FISCAL));
    }

    @Test
    void criarComSimTrazSimNaRespostaEGrava() throws Exception {
        MockHttpServletResponse res = criar("SN-1", "true");

        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
        assertThat((Boolean) JsonPath.read(corpo(res), "$.simplesNacional")).isTrue();
        assertThat(contracts.findAll()).singleElement().extracting(Contract::isSimplesNacional).isEqualTo(true);
    }

    @Test
    void criarSemOCampoOuComNaoFicaNao() throws Exception {
        MockHttpServletResponse semCampo = criar("SN-2", null);
        MockHttpServletResponse comNao = criar("SN-3", "false");

        assertThat(semCampo.getStatus()).as(corpo(semCampo)).isEqualTo(200);
        assertThat((Boolean) JsonPath.read(corpo(semCampo), "$.simplesNacional")).isFalse();
        assertThat((Boolean) JsonPath.read(corpo(comNao), "$.simplesNacional")).isFalse();
    }

    @Test
    void contratoGravadoSemMexerNoCampoComecaComoNao() {
        // Mesmo caminho dos contratos que já existiam (importação por SQL, sem a coluna no INSERT).
        Contract c = contratoDireto("SN-4");
        assertThat(contracts.findById(c.getId()).orElseThrow().isSimplesNacional()).isFalse();
    }

    @Test
    void editarDeNaoParaSimGravaEFicaNaAuditoria() throws Exception {
        Long id = ((Number) JsonPath.read(corpo(criar("SN-5", "false")), "$.id")).longValue();
        audit.deleteAll();

        MockHttpServletResponse res = editar(id, "SN-5", "true");

        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
        assertThat((Boolean) JsonPath.read(corpo(res), "$.simplesNacional")).isTrue();
        assertThat(contracts.findById(id).orElseThrow().isSimplesNacional()).isTrue();
        List<AuditLog> logs = audit.findAll().stream().filter(a -> a.getAction() == AuditAction.UPDATE).toList();
        assertThat(logs).singleElement().extracting(AuditLog::getDetails).asString().contains("Simples Nacional: Não -> Sim");
    }

    @Test
    void editarSemMudarOCampoNaoPoeSimplesNacionalNaAuditoria() throws Exception {
        Long id = ((Number) JsonPath.read(corpo(criar("SN-6", "true")), "$.id")).longValue();
        audit.deleteAll();

        assertThat(editar(id, "SN-6", "true").getStatus()).isEqualTo(200);

        String detalhes = audit.findAll().stream().filter(a -> a.getAction() == AuditAction.UPDATE)
                .findFirst().map(AuditLog::getDetails).orElse("");
        assertThat(detalhes == null ? "" : detalhes).doesNotContain("Simples Nacional");
    }

    @Test
    void variavelDoAtesteMostraSimOuNao() throws Exception {
        templates.save(new DocumentTemplate(DocumentTemplateType.PAYMENT_CHECKLIST,
                "Optante pelo Simples Nacional: {{simples_nacional}}", LocalDateTime.now(), admin));
        Contract sim = contratoDireto("SN-7");
        sim.defineSimplesNacional(true);
        contracts.save(sim);
        Contract nao = contratoDireto("SN-8");

        assertThat(previaAteste(lancamento(sim))).isEqualTo("Optante pelo Simples Nacional: Sim");
        assertThat(previaAteste(lancamento(nao))).isEqualTo("Optante pelo Simples Nacional: Não");
    }

    @Test
    void templateDoAtesteAceitaAVariavel() throws Exception {
        DocumentTemplate t = templates.save(new DocumentTemplate(DocumentTemplateType.PAYMENT_CHECKLIST,
                "ATESTE", LocalDateTime.now(), admin));

        MockHttpServletResponse res = mvc.perform(put("/api/document-templates/" + t.getId())
                .header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"Simples: {{simples_nacional}}\"}")).andReturn().getResponse();

        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
    }

    // ------------------------------------------------------------------ apoio

    private MockHttpServletResponse criar(String numero, String simplesNacional) throws Exception {
        return mvc.perform(post("/api/contracts").header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content(json(numero, simplesNacional))).andReturn().getResponse();
    }

    private MockHttpServletResponse editar(Long id, String numero, String simplesNacional) throws Exception {
        return mvc.perform(put("/api/contracts/" + id).header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content(json(numero, simplesNacional))).andReturn().getResponse();
    }

    /** Vigência longe do fim (não muda status) e o campo só entra no JSON se não for null. */
    private String json(String numero, String simplesNacional) {
        LocalDate inicio = LocalDate.now().minusMonths(1);
        String campo = simplesNacional == null ? "" : ",\"simplesNacional\":" + simplesNacional;
        return """
                {"numberContract":"%s","numberProcess":"PROC","object":"Objeto","company":"Empresa Ltda",
                 "cnpj":"11222333000181","valueGlobal":12000.00,"valueMensal":1000.00,
                 "startDate":"%s","endDate":"%s","fiscalIds":[%d],"seiProcessNumber":"SEI-SN"%s}
                """.formatted(numero, inicio, inicio.plusYears(2), fiscal.getId(), campo);
    }

    private Contract contratoDireto(String numero) {
        Contract c = new Contract();
        c.update(numero, "PROC", "Objeto", "Empresa Ltda", "11222333000181", new BigDecimal("12000.00"),
                new BigDecimal("1000.00"), LocalDate.now().minusMonths(1), LocalDate.now().plusYears(1), null, null,
                new java.util.LinkedHashSet<>(List.of(fiscal)), "SEI-SN", null);
        return contracts.save(c);
    }

    private Long lancamento(Contract contrato) {
        return lancamentos.save(new LancamentoFinanceiro("PROC-1", "NF-" + contrato.getNumberContract(),
                LocalDate.now().withDayOfMonth(1), "1", new BigDecimal("100.00"), null, contrato, admin)).getId();
    }

    private String previaAteste(Long lancamento) throws Exception {
        MockHttpServletResponse res = mvc.perform(get("/api/lancamentos/" + lancamento + "/checklist/preview")
                .header("Authorization", bearer(admin))).andReturn().getResponse();
        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
        return JsonPath.read(corpo(res), "$.content");
    }

    private static String corpo(MockHttpServletResponse res) throws Exception {
        return res.getContentAsString(StandardCharsets.UTF_8);
    }

    private String bearer(AppUser quem) {
        return "Bearer " + jwt.generate(quem.getUsername(), quem.getName());
    }
}
