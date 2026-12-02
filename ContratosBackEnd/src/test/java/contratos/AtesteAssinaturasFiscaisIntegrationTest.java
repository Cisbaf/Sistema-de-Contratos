package contratos;

import com.jayway.jsonpath.JsonPath;
import contratos.domain.AppUser;
import contratos.domain.Contract;
import contratos.domain.DocumentTemplate;
import contratos.domain.GeneratedDocument;
import contratos.domain.LancamentoFinanceiro;
import contratos.domain.Sector;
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
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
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
import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Ateste com nome e setor de TODOS os fiscais do contrato ({{assinaturas_fiscais}}), pedido de 02/12/2026.
 * Antes só saía quem gerava ({{nome_fiscal}}/{{setor_fiscal}}), e como o primeiro ateste de cada nota é reaproveitado,
 * o segundo fiscal recebia o documento com o nome do primeiro. JWT real, H2 isolado "atesteassinaturastest".
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:atesteassinaturastest;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class AtesteAssinaturasFiscaisIntegrationTest {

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
    AppUser maria;
    AppUser joao;
    AppUser semSetor;
    Sector engenharia;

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

        engenharia = sectors.save(new Sector("Departamento de Engenharia"));
        Sector compras = sectors.save(new Sector("Departamento de Compras"));
        Sector gestao = sectors.save(new Sector("Gestão"));
        admin = users.save(new AppUser("admin.ateste@test.local", "{noop}x", "Admin Ateste",
                "admin.ateste@test.local", null, gestao, PerfilUsuario.ADMIN));
        maria = users.save(new AppUser("maria@test.local", "{noop}x", "Maria Souza",
                "maria@test.local", null, engenharia, PerfilUsuario.FISCAL));
        joao = users.save(new AppUser("joao@test.local", "{noop}x", "João Pereira",
                "joao@test.local", null, compras, PerfilUsuario.FISCAL));
        semSetor = users.save(new AppUser("ana@test.local", "{noop}x", "Ana Lima",
                "ana@test.local", null, null, PerfilUsuario.FISCAL));

        templates.save(new DocumentTemplate(DocumentTemplateType.PAYMENT_CHECKLIST,
                "ATESTE\n\nNota {{numero_nota_fiscal}}\n\n{{assinaturas_fiscais}}\n\nGerado por: {{nome_fiscal}}",
                LocalDateTime.now(), admin));
    }

    @Test
    void previaTrazNomeESetorDosDoisFiscaisEmOrdemAlfabetica() throws Exception {
        Long lancamento = lancamento(contrato("AT-1", maria, joao), "NF-1");

        String texto = previa(lancamento, maria);

        assertThat(texto).contains("**João Pereira**  \n*Departamento de Compras*\n\n**Maria Souza**  \n*Departamento de Engenharia*");
        assertThat(texto).as("as variáveis antigas continuam sendo de quem gera").contains("Gerado por: Maria Souza");
        assertThat(texto).doesNotContain("{{");
    }

    @Test
    void assinaturasSaemIguaisNaoImportaQuemGera() throws Exception {
        Long lancamento = lancamento(contrato("AT-2", maria, joao), "NF-1");

        String peloJoao = assinaturas(previa(lancamento, joao));
        String pelaMaria = assinaturas(previa(lancamento, maria));
        String peloAdmin = assinaturas(previa(lancamento, admin));

        assertThat(peloJoao).isEqualTo(pelaMaria).isEqualTo(peloAdmin);
        assertThat(peloAdmin).as("Admin gerando não entra como fiscal").doesNotContain("Admin Ateste");
    }

    @Test
    void fiscalSemSetorSaiSoComONomeEUmFiscalSoNaoDeixaSobra() throws Exception {
        String doisFiscais = previa(lancamento(contrato("AT-3", semSetor, maria), "NF-1"), maria);
        assertThat(doisFiscais).contains("**Ana Lima**\n\n**Maria Souza**  \n*Departamento de Engenharia*");

        String umFiscal = previa(lancamento(contrato("AT-4", maria), "NF-2"), maria);
        assertThat(umFiscal).contains("NF-2\n\n**Maria Souza**  \n*Departamento de Engenharia*\n\nGerado por");
    }

    @Test
    void pdfDoAtesteTemOsDoisFiscaisEOSegundoFiscalRecebeOMesmoDocumento() throws Exception {
        Long lancamento = lancamento(contrato("AT-5", maria, joao), "NF-1");

        MockHttpServletResponse primeiro = gerar(lancamento, maria);
        MockHttpServletResponse segundo = gerar(lancamento, joao);

        assertThat(primeiro.getStatus()).as(corpo(primeiro)).isEqualTo(201);
        assertThat(segundo.getStatus()).as(corpo(segundo)).isEqualTo(201);
        Number idPrimeiro = JsonPath.read(corpo(primeiro), "$.id");
        Number idSegundo = JsonPath.read(corpo(segundo), "$.id");
        assertThat(idSegundo).as("reaproveita o ateste já gerado").isEqualTo(idPrimeiro);

        GeneratedDocument doc = documents.findById(idPrimeiro.longValue()).orElseThrow();
        String textoPdf = textoDoPdf(doc.getContent());
        assertThat(textoPdf).as("negrito e itálico viram formatação, sem asteriscos").doesNotContain("*");
        assertThat(textoPdf).contains("João Pereira").contains("Departamento de Compras")
                .contains("Maria Souza").contains("Departamento de Engenharia");
        assertThat(textoPdf.indexOf("João Pereira")).as("nome e setor em linhas próprias, João antes de Maria")
                .isLessThan(textoPdf.indexOf("Departamento de Compras"))
                .isLessThan(textoPdf.indexOf("Maria Souza"));
    }

    @Test
    void templateComAVariavelNovaPodeSerSalvo() throws Exception {
        String body = "{\"content\":\"ATESTE\\n\\n{{assinaturas_fiscais}}\"}";
        Long templateId = templates.findByTemplateType(DocumentTemplateType.PAYMENT_CHECKLIST).orElseThrow().getId();
        MockHttpServletResponse res = mvc.perform(put("/api/document-templates/" + templateId)
                .header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();

        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
        assertThat(templates.findByTemplateType(DocumentTemplateType.PAYMENT_CHECKLIST).orElseThrow().getContent())
                .contains("{{assinaturas_fiscais}}");
    }

    // ------------------------------------------------------------------ apoio

    private Contract contrato(String numero, AppUser... fiscais) {
        Contract c = new Contract();
        c.update(numero, "PROC", "Objeto", "Empresa Ltda", "11222333000181",
                new BigDecimal("12000.00"), new BigDecimal("1000.00"), LocalDate.of(2026, 10, 1),
                LocalDate.of(2027, 9, 30), null, null, new LinkedHashSet<>(List.of(fiscais)), "SEI-AT", null);
        return contracts.save(c);
    }

    private Long lancamento(Contract contrato, String nota) {
        return lancamentos.save(new LancamentoFinanceiro("PROC-1", nota, LocalDate.of(2026, 11, 1), "2",
                new BigDecimal("1000.00"), null, contrato, admin)).getId();
    }

    private String previa(Long lancamento, AppUser quem) throws Exception {
        MockHttpServletResponse res = mvc.perform(get("/api/lancamentos/" + lancamento + "/checklist/preview")
                .header("Authorization", bearer(quem))).andReturn().getResponse();
        assertThat(res.getStatus()).as(corpo(res)).isEqualTo(200);
        return JsonPath.read(corpo(res), "$.content");
    }

    private MockHttpServletResponse gerar(Long lancamento, AppUser quem) throws Exception {
        return mvc.perform(post("/api/lancamentos/" + lancamento + "/checklist")
                .header("Authorization", bearer(quem))).andReturn().getResponse();
    }

    /** Trecho entre o número da nota e o "Gerado por" do template de teste. */
    private static String assinaturas(String texto) {
        return texto.substring(texto.indexOf("NF-1") + 4, texto.indexOf("Gerado por")).strip();
    }

    private static String textoDoPdf(byte[] pdf) throws Exception {
        try (var documento = PDDocument.load(pdf)) {
            return new PDFTextStripper().getText(documento);
        }
    }

    private static String corpo(MockHttpServletResponse res) throws Exception {
        return res.getContentAsString(StandardCharsets.UTF_8);
    }

    private String bearer(AppUser quem) {
        return "Bearer " + jwt.generate(quem.getUsername(), quem.getName());
    }
}
