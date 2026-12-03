package contratos;

import contratos.domain.AppUser;
import contratos.domain.Contract;
import contratos.domain.Sector;
import contratos.domain.enums.ContractStatus;
import contratos.domain.enums.ContractStatusTrigger;
import contratos.domain.enums.PerfilUsuario;
import contratos.repository.AuditLogRepository;
import contratos.repository.ContractAttachmentRepository;
import contratos.repository.ContractRepository;
import contratos.repository.ContractStatusHistoryRepository;
import contratos.repository.InterestEmailConfirmationRepository;
import contratos.repository.SectorRepository;
import contratos.repository.TechnicalOpinionRepository;
import contratos.repository.UserRepository;
import contratos.service.ContractStatusService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Atualização por prazo na subida do backend (defeito achado em 02/12/2026 no MySQL de teste e no servidor).
 * Antes, o {@code @PostConstruct} chamava {@code runDailyDeadlineUpdate()} pelo próprio objeto: o {@code @Transactional}
 * não valia, a linha DEADLINE ia para o histórico mas o contrato continuava EM_VIGENCIA, e cada reinício repetia a linha.
 * Aqui a chamada é feita no objeto de verdade (sem o proxy do Spring), que é o caminho da subida e do agendador.
 * H2 isolado "deadlinestartuptest".
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:deadlinestartuptest;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class ContractDeadlineStartupIntegrationTest {

    private static final LocalDate HOJE = LocalDate.now();

    @Autowired ContractStatusService statusService;
    @Autowired UserRepository users;
    @Autowired SectorRepository sectors;
    @Autowired ContractRepository contracts;
    @Autowired ContractAttachmentRepository attachments;
    @Autowired ContractStatusHistoryRepository history;
    @Autowired InterestEmailConfirmationRepository interests;
    @Autowired TechnicalOpinionRepository opinions;
    @Autowired AuditLogRepository audit;

    AppUser fiscal;

    @BeforeEach
    void setUp() {
        audit.deleteAll();
        history.deleteAll();
        interests.deleteAll();
        opinions.deleteAll();
        attachments.deleteAll();
        contracts.deleteAll();
        users.deleteAll();
        sectors.deleteAll();
        Sector setor = sectors.save(new Sector("Setor Prazo"));
        fiscal = users.save(new AppUser("fiscal.prazo@test.local", "{noop}x", "Fiscal Prazo",
                "fiscal.prazo@test.local", null, setor, PerfilUsuario.FISCAL));
    }

    @Test
    void subidaGravaOStatusNoContratoENaoSoNoHistorico() {
        Long perto = contrato("PRZ-1", HOJE.plusMonths(2));
        Long longe = contrato("PRZ-2", HOJE.plusYears(1));

        semProxy().executarAoIniciar();

        assertThat(statusDe(perto)).isEqualTo(ContractStatus.AGUARDANDO_EMAIL_INTERESSE);
        assertThat(statusDe(longe)).isEqualTo(ContractStatus.EM_VIGENCIA);
        assertThat(linhasDeadline(perto)).isEqualTo(1);
        assertThat(linhasDeadline(longe)).isZero();
    }

    @Test
    void reiniciarDeNovoNaoRepeteALinhaDoHistorico() {
        Long perto = contrato("PRZ-3", HOJE.plusMonths(2));

        semProxy().executarAoIniciar();
        semProxy().executarAoIniciar();
        semProxy().runDailyDeadlineUpdate(); // mesmo caminho do agendador das 01:00

        assertThat(statusDe(perto)).isEqualTo(ContractStatus.AGUARDANDO_EMAIL_INTERESSE);
        assertThat(linhasDeadline(perto)).as("uma linha só, mesmo com três execuções").isEqualTo(1);
    }

    // ------------------------------------------------------------------ apoio

    /** O objeto de verdade por trás do proxy: chamadas aqui não ganham @Transactional de graça. */
    private ContractStatusService semProxy() {
        return AopTestUtils.getUltimateTargetObject(statusService);
    }

    private Long contrato(String numero, LocalDate fim) {
        Contract c = new Contract();
        c.update(numero, "PROC", "Objeto", "Empresa Ltda", "11222333000181", new BigDecimal("12000.00"),
                new BigDecimal("1000.00"), HOJE.minusYears(1), fim, null, null,
                new LinkedHashSet<>(List.of(fiscal)), "SEI-PRZ", null);
        return contracts.save(c).getId();
    }

    private ContractStatus statusDe(Long id) {
        return contracts.findById(id).orElseThrow().getStatus();
    }

    private long linhasDeadline(Long contractId) {
        return history.findAll().stream()
                .filter(h -> h.getStatusTrigger() == ContractStatusTrigger.DEADLINE)
                .filter(h -> contractIdDe(h).equals(contractId))
                .count();
    }

    private Long contractIdDe(contratos.domain.ContractStatusHistory h) {
        return h.getContract().getId();
    }
}
