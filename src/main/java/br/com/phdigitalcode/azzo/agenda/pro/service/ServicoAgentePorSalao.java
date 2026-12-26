package br.com.phdigitalcode.azzo.agenda.pro.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.phdigitalcode.azzo.agenda.pro.dto.AgentePorSalaoDtos;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Tenant;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantWhatsAppConfig;
import br.com.phdigitalcode.azzo.agenda.pro.exception.ApiClientErrorException;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AgenteApiClient;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditConstants;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditEventCommand;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditService;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantWhatsAppConfigRepository;
import br.com.phdigitalcode.azzo.agenda.pro.security.AuthenticatedUser;

/** A chave da gestao, por salao: agente novo (ligado) ou {@code api_assistant} (desligado). */
@Service
public class ServicoAgentePorSalao {

  private static final Logger LOG = LoggerFactory.getLogger(ServicoAgentePorSalao.class);

  private final TenantRepository saloes;
  private final TenantWhatsAppConfigRepository configuracoes;
  private final AgenteApiClient agente;
  private final AuditService auditoria;
  private final AuthenticatedUser usuario;

  public ServicoAgentePorSalao(
      TenantRepository saloes,
      TenantWhatsAppConfigRepository configuracoes,
      AgenteApiClient agente,
      AuditService auditoria,
      AuthenticatedUser usuario) {
    this.saloes = saloes;
    this.configuracoes = configuracoes;
    this.agente = agente;
    this.auditoria = auditoria;
    this.usuario = usuario;
  }

  @Transactional(readOnly = true)
  public AgentePorSalaoDtos.Lista listar() {
    Map<UUID, TenantWhatsAppConfig> porSalao = configuracoes.findAll().stream()
        .collect(Collectors.toMap(TenantWhatsAppConfig::getTenantId, Function.identity()));
    List<AgentePorSalaoDtos.Item> itens = saloes.findAll(Sort.by("name")).stream()
        .map(s -> item(s, porSalao.get(s.getId())))
        .toList();
    return new AgentePorSalaoDtos.Lista(agente.configurado(), itens);
  }

  @Transactional
  public AgentePorSalaoDtos.Item alterar(UUID tenantId, boolean ativo) {
    Tenant salao = saloes.findById(tenantId)
        .orElseThrow(() -> new ApiClientErrorException("Salão não encontrado.", 404));
    TenantWhatsAppConfig config = configuracoes.findByTenantIdOrCreate(tenantId);
    // Desligar e sempre permitido: e a saida quando algo da errado.
    if (ativo && !agente.configurado()) {
      throw new ApiClientErrorException("O agente não está configurado neste ambiente.", 409);
    }
    if (ativo && !config.isCanSchedule()) {
      throw new ApiClientErrorException(
          "Este salão não permite agendar pelo chat. Libere essa permissão no salão antes de ligar o agente.", 409);
    }
    boolean antes = config.isAgenteAtivo();
    if (antes != ativo) {
      config.setAgenteAtivo(ativo);
      configuracoes.save(config);
      auditar(tenantId, antes, ativo);
      LOG.info("agente.porSalao tenant={} ativo={}", tenantId, ativo);
    }
    return item(salao, config);
  }

  private AgentePorSalaoDtos.Item item(Tenant salao, TenantWhatsAppConfig c) {
    return new AgentePorSalaoDtos.Item(
        salao.getId().toString(), salao.getName(),
        c != null && c.isWhatsappEnabled(), c == null || c.isCanSchedule(), c != null && c.isAgenteAtivo());
  }

  private void auditar(UUID tenantId, boolean antes, boolean depois) {
    try {
      AuditEventCommand comando = new AuditEventCommand();
      comando.tenantId = tenantId;
      comando.actorUserId = usuario.idOuNulo();
      comando.module = AuditConstants.Module.SYSTEM;
      comando.action = depois ? "ADMIN_AGENTE_LIGADO" : "ADMIN_AGENTE_DESLIGADO";
      comando.entityType = "TENANT_WHATSAPP_CONFIG";
      comando.entityId = tenantId.toString();
      comando.sourceChannel = AuditConstants.SourceChannel.API;
      comando.before = Map.of("agenteAtivo", antes);
      comando.after = Map.of("agenteAtivo", depois);
      auditoria.recordSuccessIsolated(comando);
    } catch (RuntimeException e) {
      LOG.warn("agente.porSalao.auditoriaFalhou tenant={}", tenantId, e);
    }
  }
}
