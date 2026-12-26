package br.com.phdigitalcode.azzo.agenda.pro.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;

/** Contratos da chave "quem responde a cliente" da gestao ({@code /api/v1/admin/system/agente}). */
public final class AgentePorSalaoDtos {

  private AgentePorSalaoDtos() {}

  /** {@code podeAgendar=false}: o salao nao aceita agendamento pelo chat, e o agente nao pode ser ligado nele. */
  public record Item(
      String tenantId, String tenantName, boolean whatsappEnabled, boolean podeAgendar, boolean agenteAtivo) {}

  /** {@code disponivel=false}: este ambiente nao tem o endereco ou a chave do agente. */
  public record Lista(boolean disponivel, List<Item> items) {}

  public record Alteracao(@NotNull(message = "Informe se o agente fica ligado ou desligado.") Boolean ativo) {}
}
