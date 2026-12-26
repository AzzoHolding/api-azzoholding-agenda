package br.com.phdigitalcode.azzo.agenda.pro.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import br.com.phdigitalcode.azzo.agenda.pro.dto.assistant.AssistantMessageRequest;
import br.com.phdigitalcode.azzo.agenda.pro.dto.assistant.AssistantMessageResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.assistant.AssistantStage;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.ChatChannel;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusNotification;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AgenteApiClient;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AssistantApiClient;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantWhatsAppConfigRepository;

/**
 * Quem responde a mensagem da cliente: o agente novo, se a gestao ligou neste salao, ou o {@code api_assistant}.
 *
 * <p>Ponto unico dos tres canais (WhatsApp, Telegram e chat da area da cliente). A resposta do agente sai no formato do
 * assistant, para o resto do fluxo (modo manual, retomada de agendamento abandonado, historico do chat) nao mudar.
 *
 * <p>Se o agente falhar, a excecao sobe e o canal responde a mensagem de falha de sempre. Nao caimos no assistant no meio
 * da conversa: ele nao sabe o que ja foi combinado e poderia marcar de novo.
 */
@Service
public class AtendimentoAutomatico {

  private static final Logger LOG = LoggerFactory.getLogger(AtendimentoAutomatico.class);

  /** Canal do sino para "o cliente pediu uma pessoa"; o mesmo que o api_assistant usa. */
  static final String CANAL_ATENDIMENTO_HUMANO = "WHATSAPP_HUMAN_HANDOFF";
  private static final long JANELA_DO_AVISO_SEGUNDOS = 10 * 60L;

  private final TenantWhatsAppConfigRepository configuracoes;
  private final AssistantApiClient assistant;
  private final AgenteApiClient agente;
  private final RespostaAoLembrete respostaAoLembrete;
  private final NotificationPublisher notificacoes;

  public AtendimentoAutomatico(
      TenantWhatsAppConfigRepository configuracoes,
      AssistantApiClient assistant,
      AgenteApiClient agente,
      RespostaAoLembrete respostaAoLembrete,
      NotificationPublisher notificacoes) {
    this.configuracoes = configuracoes;
    this.assistant = assistant;
    this.agente = agente;
    this.respostaAoLembrete = respostaAoLembrete;
    this.notificacoes = notificacoes;
  }

  public AssistantMessageResponse responder(
      UUID tenantId, UUID clientId, ChatChannel canal, String identificador, String nome, String texto) {
    if (!agenteAtende(tenantId)) {
      return assistant.processarMensagem(tenantId.toString(), identificador, nome, new AssistantMessageRequest(texto));
    }

    // Lembrete so sai por WhatsApp e Telegram.
    if (canal != ChatChannel.AREA_CLIENTE) {
      Optional<String> confirmada = respostaAoLembrete.tentar(tenantId, clientId, texto);
      if (confirmada.isPresent()) {
        AssistantMessageResponse r = new AssistantMessageResponse(confirmada.get());
        r.stage = AssistantStage.AWAITING_APPOINTMENT_CONFIRMATION;
        return r;
      }
    }

    AgenteApiClient.Resposta resposta =
        agente.conversar(sessao(tenantId, identificador), tenantId, clientId, texto);
    if (resposta == null) return null;
    LOG.info(
        "atendimento.agente.ok tenant={} canal={} etapa={} concluida={} humano={}",
        tenantId, canal, resposta.etapa(), resposta.concluida(), resposta.encaminharParaHumano());
    if (resposta.encaminharParaHumano()) avisarEquipe(tenantId, canal, identificador, nome, texto);
    return noFormatoDoAssistant(resposta);
  }

  /**
   * Ligado na gestao, configurado no ambiente e com permissao de agendar. Esta ultima porque o agente ainda nao le
   * {@code can_schedule}: num salao que nao aceita agendamento pelo chat, ele agendaria assim mesmo.
   */
  boolean agenteAtende(UUID tenantId) {
    return agente.configurado()
        && configuracoes.findById(tenantId).map(c -> c.isAgenteAtivo() && c.isCanSchedule()).orElse(false);
  }

  /** O agente so aceita letras, numeros, - e _, ate 64: o resumo cabe e nao leva o telefone para os logs dele. */
  static String sessao(UUID tenantId, String identificador) {
    try {
      byte[] resumo = MessageDigest.getInstance("SHA-256")
          .digest((tenantId + "|" + identificador).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(resumo);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponivel", e);
    }
  }

  static AssistantMessageResponse noFormatoDoAssistant(AgenteApiClient.Resposta resposta) {
    AssistantMessageResponse r = new AssistantMessageResponse(resposta.resposta());
    r.stage = resposta.concluida() ? AssistantStage.COMPLETED : etapa(resposta.etapa());
    Map<String, String> dados = resposta.dados() == null ? Map.of() : resposta.dados();
    copiar(dados, "servico", r, "serviceName");
    copiar(dados, "profissional", r, "professionalName");
    copiar(dados, "data", r, "date");
    copiar(dados, "hora", r, "time");
    if (resposta.encaminharParaHumano()) {
      r.slots.put("manualInterventionReason", ChatService.MOTIVO_CLIENTE_PEDIU_ATENDENTE);
    }
    return r;
  }

  private static void copiar(Map<String, String> dados, String de, AssistantMessageResponse r, String para) {
    String valor = dados.get(de);
    if (valor != null && !valor.isBlank()) r.slots.put(para, valor);
  }

  private static AssistantStage etapa(String etapa) {
    return switch (etapa == null ? "" : etapa) {
      case "SERVICO" -> AssistantStage.ASK_SERVICE;
      case "PROFISSIONAL" -> AssistantStage.ASK_PROFESSIONAL;
      case "DATA" -> AssistantStage.ASK_DATE;
      case "HORA" -> AssistantStage.ASK_TIME;
      case "CONFIRMACAO", "NOME", "TELEFONE" -> AssistantStage.CONFIRMATION;
      case "ESCOLHER_AGENDAMENTO", "CONFIRMAR_CANCELAMENTO" -> AssistantStage.ASK_CANCEL_APPOINTMENT;
      // NENHUMA: nada pendente (duvida, despedida). Sem etapa nao abre retomada de "agendamento abandonado".
      default -> null;
    };
  }

  /** Sino da equipe. Melhor esforco: a resposta ao cliente sai mesmo se o aviso falhar. */
  private void avisarEquipe(UUID tenantId, ChatChannel canal, String identificador, String nome, String texto) {
    try {
      String quem = nome != null && !nome.isBlank() ? nome.strip() : "Um cliente";
      String por = switch (canal) {
        case TELEGRAM -> "pelo Telegram";
        case AREA_CLIENTE -> "pela área da cliente";
        default -> "pelo WhatsApp";
      };
      String mensagem = texto == null ? "" : texto.strip();
      if (mensagem.length() > 200) mensagem = mensagem.substring(0, 200) + "...";
      notificacoes.publish(
          tenantId, null, null, CANAL_ATENDIMENTO_HUMANO, identificador,
          quem + " precisa de uma pessoa da equipe " + por + ": \"" + mensagem + "\"",
          StatusNotification.SENT, null, null, JANELA_DO_AVISO_SEGUNDOS);
    } catch (RuntimeException e) {
      LOG.warn("atendimento.agente.avisoFalhou tenant={}", tenantId, e);
    }
  }
}
