package br.com.phdigitalcode.azzo.agenda.pro.service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import br.com.phdigitalcode.azzo.agenda.pro.entity.Notification;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.ChatMessageDirection;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusAgendamento;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusNotification;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ChatMessageRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.NotificationRepository;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;
import br.com.phdigitalcode.azzo.agenda.pro.util.TextoSemAcento;

/**
 * O "CONFIRMAR" que o lembrete pede ("Responda CONFIRMAR ou CANCELAR"), nos saloes atendidos pelo agente novo.
 *
 * <p>O {@code api_assistant} recebe esse contexto semeado; o agente nao sabe que houve lembrete, e um "sim" solto nao
 * quer dizer nada para ele. Aqui se resolve so o sim: "cancelar" e "remarcar" seguem para o agente, que mostra o
 * agendamento e confirma antes de mexer.
 */
@Service
public class RespostaAoLembrete {

  private static final Logger LOG = LoggerFactory.getLogger(RespostaAoLembrete.class);
  private static final ZoneId ZONA_BR = ZoneId.of("America/Sao_Paulo");
  /** O lembrete entra no chat logo depois do envio: essa mensagem nao conta como "ja conversaram depois dele". */
  private static final long FOLGA_SEGUNDOS = 60;

  private static final List<String> CANAIS_DE_LEMBRETE = List.of(
      "WHATSAPP_REMINDER", "WHATSAPP_REMINDER_HOURS", "TELEGRAM_REMINDER", "TELEGRAM_REMINDER_HOURS");

  /** A mensagem inteira e um sim. Qualquer coisa a mais ("sim, mas posso levar meu filho?") vai para o agente. */
  private static final Pattern SIM = Pattern.compile(
      "(?:sim|s|ok|okay|isso|certo|claro|(?:sim )?(?:pode )?confirm(?:ar|o|a|ado|ada)|(?:sim )?(?:eu )?vou(?: sim)?"
          + "|(?:sim )?estarei (?:la|ai)|ta confirmado|esta confirmado)(?: obrigad[oa])?");

  private final NotificationRepository notificacoes;
  private final ChatMessageRepository mensagens;
  private final ServicoAgendamentos agendamentos;
  private final ContextoTenant contextoTenant;

  public RespostaAoLembrete(
      NotificationRepository notificacoes,
      ChatMessageRepository mensagens,
      ServicoAgendamentos agendamentos,
      ContextoTenant contextoTenant) {
    this.notificacoes = notificacoes;
    this.mensagens = mensagens;
    this.agendamentos = agendamentos;
    this.contextoTenant = contextoTenant;
  }

  /** A resposta a mandar, ou vazio quando a mensagem nao e um sim a um lembrete em aberto. */
  public Optional<String> tentar(UUID tenantId, UUID clientId, String texto) {
    if (tenantId == null || clientId == null || !ehSim(texto)) return Optional.empty();

    Optional<Notification> lembrete = notificacoes
        .enviadasDeAtendimentosFuturos(
            tenantId, clientId, CANAIS_DE_LEMBRETE, StatusNotification.SENT, LocalDate.now(ZONA_BR),
            List.of(StatusAgendamento.PENDING, StatusAgendamento.CONFIRMED))
        .stream()
        .findFirst();
    if (lembrete.isEmpty()) return Optional.empty();
    // Se a conversa andou depois do lembrete, o "sim" responde a outra pergunta (ex.: "Posso efetivar?").
    if (mensagens.existsByTenantIdAndClientIdAndDirectionAndCreatedAtAfter(
        tenantId, clientId, ChatMessageDirection.OUTBOUND, lembrete.get().getSentAt().plusSeconds(FOLGA_SEGUNDOS))) {
      return Optional.empty();
    }

    UUID agendamento = lembrete.get().getAppointmentId();
    contextoTenant.definirTenantId(tenantId);
    try {
      agendamentos.atualizarStatus(agendamento, StatusAgendamento.CONFIRMED.name());
      LOG.info("lembrete.presencaConfirmada tenant={} appointment={}", tenantId, agendamento);
      return Optional.of("Presença confirmada! Esperamos por você. Se precisar de algo, é só chamar.");
    } catch (RuntimeException e) {
      LOG.warn("lembrete.confirmacaoFalhou tenant={} appointment={}", tenantId, agendamento, e);
      return Optional.of("Não consegui confirmar sua presença agora. Por favor, entre em contato com o salão.");
    } finally {
      contextoTenant.limparTenantIdOverride();
    }
  }

  static boolean ehSim(String texto) {
    String t = TextoSemAcento.de(texto).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").strip();
    if (t.isEmpty()) return texto != null && texto.contains("👍");
    return SIM.matcher(t).matches();
  }
}
