package contratos.service;

import contratos.api.dto.DocumentTemplate.DocumentTemplateCreateRequest;
import contratos.api.dto.DocumentTemplate.DocumentTemplateResponse;
import contratos.api.dto.DocumentTemplate.DocumentTemplateUpdateRequest;
import contratos.domain.AppUser;
import contratos.domain.DocumentTemplate;
import contratos.domain.enums.AuditAction;
import contratos.domain.enums.AuditEntityType;
import contratos.domain.enums.DocumentTemplateType;
import contratos.domain.enums.PerfilUsuario;
import contratos.exception.ConflictException;
import contratos.repository.DocumentTemplateRepository;
import contratos.repository.UserRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class DocumentTemplateService {
    private final DocumentTemplateRepository docRepository;
    private final UserRepository userRepository;
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{(\\w+)}}");
    private final AuditService auditService;


    @Transactional(readOnly = true)
    public List<DocumentTemplateResponse> findAll(String username) {
        var user = userRepository.findByUsername(username).orElseThrow(() -> new EntityNotFoundException("Usuário não encontrado"));

        ensureCanManage(user);

        return docRepository.findAll().stream().map(DocumentTemplateService::toResponse).toList();
    }

    @Transactional
    public DocumentTemplateResponse createTemplate(DocumentTemplateCreateRequest request, String username) {
        Objects.requireNonNull(request);
        Objects.requireNonNull(username);

        var user = userRepository.findByUsername(username).orElseThrow(() -> new EntityNotFoundException("Usuário não encontrado"));

        ensureCanManage(user);

        validateVariables(request.content(), request.templateType());

        if (docRepository.existsByTemplateType(request.templateType())) {
            throw new ConflictException(
                    "Já existe um template desse tipo"
            );
        }

        var newTemplate = new DocumentTemplate(request.templateType(), request.content(), LocalDateTime.now(ZoneId.of("America/Sao_Paulo")), user);
        var created = docRepository.save(newTemplate);

        auditService.record(user, AuditAction.CREATE, AuditEntityType.TEMPLATE, created.getId(),
                null, "Template " + created.getTemplateType() + " criado", null);

        return toResponse(created);
    }

    @Transactional
    public DocumentTemplateResponse updateTemplate(Long id, DocumentTemplateUpdateRequest request, String username) {
        Objects.requireNonNull(request);
        Objects.requireNonNull(username);
        var user = userRepository.findByUsername(username).orElseThrow(() -> new EntityNotFoundException("Usuário não encontrado"));
        var oldTemplate = docRepository.findById(id).orElseThrow(() -> new EntityNotFoundException("Template não encontrado"));

        ensureCanManage(user);

        validateVariables(request.content(), oldTemplate.getTemplateType());

        oldTemplate.updateContent(request.content(), LocalDateTime.now(ZoneId.of("America/Sao_Paulo")), user);

        auditService.record(user, AuditAction.UPDATE, AuditEntityType.TEMPLATE, oldTemplate.getId(),
                null, "Template " + oldTemplate.getTemplateType() + " atualizado", null);

        return toResponse(oldTemplate);
    }

    private static DocumentTemplateResponse toResponse(DocumentTemplate template) {
        return new DocumentTemplateResponse(
                template.getId(),
                template.getTemplateType(),
                template.getContent(),
                template.getUpdatedAt(),
                template.getUpdatedBy().getId(),
                template.getUpdatedBy().getName()
        );
    }

    private void validateVariables(String content, DocumentTemplateType templateType) {

        Set<String> permitidas = allowedVariables(templateType);
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(content);
        Set<String> invalidas = new HashSet<>();

        while (matcher.find()) {
            var variavel = matcher.group(1);
            if (!permitidas.contains(variavel)) {
                invalidas.add(variavel);
            }
        }
        if (!invalidas.isEmpty()) {
            throw new IllegalArgumentException("Variáveis não permitidas para este tipo de template: " + String.join(", ", invalidas));
        }
    }

    private void ensureCanManage(AppUser user) {
        boolean podeGerenciar = user.getPerfil() == PerfilUsuario.ADMIN || user.getPerfil() == PerfilUsuario.CONTROLE_INTERNO;

        if (!podeGerenciar) {
            throw new AccessDeniedException(
                    "Você não pode gerenciar templates"
            );
        }
    }

    private Set<String> allowedVariables(DocumentTemplateType templateType) {
        return switch (templateType) {
            case INTEREST_EMAIL -> Set.of(
                    "numero_contrato",
                    "objeto_contrato",
                    "numero_processo",
                    "empresa",
                    "cnpj",
                    "data_termino",
                    "nomes_fiscais"
            );

            case TECHNICAL_OPINION -> Set.of(
                    "numero_contrato",
                    "objeto_contrato",
                    "numero_processo",
                    "empresa",
                    "cnpj",
                    "data_termino",
                    "nomes_fiscais",
                    "observacoes"
            );

            case SUPPLIER_RENEWAL_EMAIL -> Set.of(
                    "numero_contrato",
                    "empresa",
                    "cnpj",
                    "objeto_contrato",
                    "data_termino",
                    "numero_processo",
                    "nome_fiscal"
            );

            // Ateste dos fiscais (botão "Gerar Checklist" do lançamento financeiro)
            case PAYMENT_CHECKLIST -> Set.of(
                    "numero_contrato",
                    "data_inicio",
                    "data_termino",
                    "mes_referencia",
                    "numero_nota_fiscal",
                    "nome_fiscal",
                    "setor_fiscal",
                    "assinaturas_fiscais",
                    "simples_nacional"
            );
        };
    }
}
