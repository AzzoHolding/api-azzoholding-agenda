package br.com.phdigitalcode.azzo.agenda.pro.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import br.com.phdigitalcode.azzo.agenda.pro.dto.assistant.AssistantMessageResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.assistant.AssistantStage;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantWhatsAppConfig;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.ChatChannel;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusNotification;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AgenteApiClient;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AssistantApiClient;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantWhatsAppConfigRepository;

class AtendimentoAutomaticoTest {

  private static final UUID SALAO = UUID.randomUUID();
  private static final UUID CLIENTE = UUID.randomUUID();
  private static final String FONE = "5511999998888";

  private final TenantWhatsAppConfigRepository configuracoes = mock(TenantWhatsAppConfigRepository.class);
  private final AssistantApiClient assistant = mock(AssistantApiClient.class);
  private final AgenteApiClient agente = mock(AgenteApiClient.class);
  private final RespostaAoLembrete lembrete = mock(RespostaAoLembrete.class);
  private final NotificationPublisher sino = mock(NotificationPublisher.class);
  private final AtendimentoAutomatico atendimento =
      new AtendimentoAutomatico(configuracoes, assistant, agente, lembrete, sino);
  private final TenantWhatsAppConfig config = new TenantWhatsAppConfig();

  @BeforeEach
  void preparar() {
    config.setTenantId(SALAO);
    config.setAgenteAtivo(true);
    config.setCanSchedule(true);
    when(agente.configurado()).thenReturn(true);
    when(configuracoes.findById(SALAO)).thenReturn(Optional.of(config));
    when(lembrete.tentar(any(), any(), any())).thenReturn(Optional.empty());
    when(assistant.processarMensagem(anyString(), anyString(), any(), any())).thenReturn(new AssistantMessageResponse("assistant"));
  }

  private AssistantMessageResponse falar(ChatChannel canal, String texto) {
    return atendimento.responder(SALAO, CLIENTE, canal, FONE, "Maria", texto);
  }

  private void agenteDevolve(String etapa, boolean concluida, boolean humano) {
    when(agente.conversar(anyString(), eq(SALAO), eq(CLIENTE), anyString())).thenReturn(new AgenteApiClient.Resposta(
        "agente", etapa, Map.of("servico", "Corte", "data", "2026-12-28", "hora", "10:00"), concluida, humano));
  }

  @Test
  void ligadoChamaSoOAgente() {
    agenteDevolve("HORA", false, false);
    AssistantMessageResponse r = falar(ChatChannel.WHATSAPP, "quero um corte");
    assertThat(r.reply).isEqualTo("agente");
    assertThat(r.stage).isEqualTo(AssistantStage.ASK_TIME);
    assertThat(r.slots).containsEntry("serviceName", "Corte").containsEntry("date", "2026-12-28").containsEntry("time", "10:00")
        .doesNotContainKey("manualInterventionReason");
    verifyNoInteractions(assistant, sino);
  }

  @Test
  void desligadoSemConfiguracaoSemPermissaoOuSemEnderecoChamaSoOAssistant() {
    config.setAgenteAtivo(false);
    assertThat(falar(ChatChannel.WHATSAPP, "oi").reply).isEqualTo("assistant");
    config.setAgenteAtivo(true);
    config.setCanSchedule(false);
    assertThat(falar(ChatChannel.TELEGRAM, "oi").reply).isEqualTo("assistant");
    config.setCanSchedule(true);
    when(agente.configurado()).thenReturn(false);
    assertThat(falar(ChatChannel.AREA_CLIENTE, "oi").reply).isEqualTo("assistant");
    when(agente.configurado()).thenReturn(true);
    when(configuracoes.findById(SALAO)).thenReturn(Optional.empty());
    assertThat(falar(ChatChannel.WHATSAPP, "oi").reply).isEqualTo("assistant");
    verify(agente, never()).conversar(any(), any(), any(), any());
    verifyNoInteractions(lembrete);
  }

  @Test
  void pedidoDePessoaAvisaAEquipeEPoeAConversaEmModoManual() {
    agenteDevolve("NENHUMA", false, true);
    AssistantMessageResponse r = falar(ChatChannel.WHATSAPP, "quero falar com uma pessoa");
    assertThat(r.slots).containsEntry("manualInterventionReason", ChatService.MOTIVO_CLIENTE_PEDIU_ATENDENTE);
    verify(sino).publish(eq(SALAO), isNull(), isNull(), eq("WHATSAPP_HUMAN_HANDOFF"), eq(FONE),
        contains("Maria"), eq(StatusNotification.SENT), isNull(), isNull(), anyLong());
  }

  @Test
  void avisoQueFalhaNaoDeixaAClienteSemResposta() {
    agenteDevolve("NENHUMA", false, true);
    doThrow(new IllegalStateException("fora")).when(sino).publish(any(), any(), any(UUID.class), any(), any(), any(), any(), any(), any(), any());
    doThrow(new IllegalStateException("fora")).when(sino).publish(any(), isNull(), isNull(), any(), any(), any(), any(), any(), any(), any());
    assertThat(falar(ChatChannel.TELEGRAM, "quero uma pessoa").reply).isEqualTo("agente");
  }

  @Test
  void agenteForaDoArNaoCaiNoAssistantNoMeioDaConversa() {
    when(agente.conversar(any(), any(), any(), any())).thenThrow(new IllegalStateException("fora"));
    assertThatThrownBy(() -> falar(ChatChannel.WHATSAPP, "oi")).isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(assistant);
  }

  @Test
  void simAoLembreteNaoVaiAoAgente() {
    when(lembrete.tentar(SALAO, CLIENTE, "CONFIRMAR")).thenReturn(Optional.of("Presença confirmada!"));
    AssistantMessageResponse r = falar(ChatChannel.WHATSAPP, "CONFIRMAR");
    assertThat(r.reply).isEqualTo("Presença confirmada!");
    assertThat(r.stage).isEqualTo(AssistantStage.AWAITING_APPOINTMENT_CONFIRMATION);
    verify(agente, never()).conversar(any(), any(), any(), any());
  }

  @Test
  void naAreaDaClienteNaoHaLembrete() {
    agenteDevolve("CONFIRMACAO", true, false);
    assertThat(falar(ChatChannel.AREA_CLIENTE, "sim").stage).isEqualTo(AssistantStage.COMPLETED);
    verifyNoInteractions(lembrete);
  }

  @Test
  void sessaoEEstavelSeparaSaloesENaoLevaOTelefone() {
    String s = AtendimentoAutomatico.sessao(SALAO, FONE);
    assertThat(s).matches("[A-Za-z0-9_-]{1,64}").doesNotContain(FONE).isEqualTo(AtendimentoAutomatico.sessao(SALAO, FONE));
    assertThat(AtendimentoAutomatico.sessao(UUID.randomUUID(), FONE)).isNotEqualTo(s);
  }
}
