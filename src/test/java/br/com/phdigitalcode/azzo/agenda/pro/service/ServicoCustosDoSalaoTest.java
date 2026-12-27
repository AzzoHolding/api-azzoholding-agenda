package br.com.phdigitalcode.azzo.agenda.pro.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantWhatsAppConfig;
import br.com.phdigitalcode.azzo.agenda.pro.integration.WhatsAppClient;
import br.com.phdigitalcode.azzo.agenda.pro.integration.WhatsAppClient.CustosDaMeta;
import br.com.phdigitalcode.azzo.agenda.pro.integration.WhatsAppClient.PontoDeCusto;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ChatMessageRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantWhatsAppConfigRepository;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;

class ServicoCustosDoSalaoTest {

  private static final Instant AGORA = Instant.parse("2026-12-27T15:00:00Z");
  private final UUID salao = UUID.randomUUID();
  private final TenantWhatsAppConfigRepository configuracoes = mock(TenantWhatsAppConfigRepository.class);
  private final WhatsAppClient meta = mock(WhatsAppClient.class);
  private final ChatMessageRepository mensagens = mock(ChatMessageRepository.class);
  private ServicoCustosDoSalao servico;

  @BeforeEach
  void preparar() {
    ContextoTenant contexto = mock(ContextoTenant.class);
    when(contexto.obterTenantIdOuFalhar()).thenReturn(salao);
    TenantWhatsAppConfig config = new TenantWhatsAppConfig();
    config.setTenantId(salao);
    config.setWhatsappAccessTokenEnc("enc");
    config.setWhatsappBusinessAccountId("waba");
    when(configuracoes.findById(salao)).thenReturn(Optional.of(config));
    when(mensagens.movimentoPorCanal(eq(salao), any(), any()))
        .thenReturn(List.<Object[]>of(new Object[] {"WHATSAPP", 10L, 8L, 1L}));
    servico = new ServicoCustosDoSalao(contexto, configuracoes, meta, mensagens, Clock.fixed(AGORA, ZoneOffset.UTC));
  }

  private void metaResponde(PontoDeCusto... pontos) {
    when(meta.consultarCustos(any(), any(), any())).thenReturn(new CustosDaMeta("BRL", List.of(pontos)));
  }

  @Test
  void somaOsDiasPorCategoriaESeparaOGratisDoCobrado() {
    metaResponde(
        new PontoDeCusto("UTILITY", "REGULAR", 3, new BigDecimal("0.12")),
        new PontoDeCusto("UTILITY", "REGULAR", 2, new BigDecimal("0.08")),
        new PontoDeCusto("SERVICE", "FREE_CUSTOMER_SERVICE", 40, null));

    var r = servico.doMes("2026-12");

    assertThat(r.whatsapp().situacao()).isEqualTo("OK");
    assertThat(r.whatsapp().moeda()).isEqualTo("BRL");
    assertThat(r.whatsapp().total()).isEqualByComparingTo("0.20");
    assertThat(r.whatsapp().mensagensCobradas()).isEqualTo(5);
    assertThat(r.whatsapp().mensagensGratis()).isEqualTo(40);
    assertThat(r.whatsapp().categorias()).extracting("categoria").containsExactly("UTILITY", "SERVICE");
    assertThat(r.canais()).singleElement().hasFieldOrPropertyWithValue("comFalha", 1L);
  }

  @Test
  void mensagemCobradaSemValorNaoViraZero() {
    metaResponde(new PontoDeCusto("MARKETING", "REGULAR", 3, null));

    var w = servico.doMes("2026-12").whatsapp();

    assertThat(w.situacao()).isEqualTo("SEM_VALOR");
    assertThat(w.total()).isNull();
    assertThat(w.mensagensCobradas()).isEqualTo(3);
  }

  @Test
  void falhaDaMetaNaoDerrubaOMovimento() {
    when(meta.consultarCustos(any(), any(), any())).thenThrow(new IllegalStateException("fora"));

    var r = servico.doMes(null);

    assertThat(r.mes()).isEqualTo("2026-12");
    assertThat(r.whatsapp().situacao()).isEqualTo("INDISPONIVEL");
    assertThat(r.whatsapp().total()).isNull();
    assertThat(r.canais()).hasSize(1);
  }

  @Test
  void salaoSemConexaoNaoPerguntaAMeta() {
    when(configuracoes.findById(salao)).thenReturn(Optional.empty());

    assertThat(servico.doMes(null).whatsapp().situacao()).isEqualTo("SEM_CONEXAO");
    verify(meta, never()).consultarCustos(any(), any(), any());
  }

  @Test
  void usaOFusoDoSalaoENaoPassaDeAgora() {
    metaResponde();

    servico.doMes("2026-12");
    servico.doMes("2026-01");

    verify(meta).consultarCustos(any(), eq(Instant.parse("2026-12-01T03:00:00Z")), eq(AGORA));
    verify(meta).consultarCustos(any(), eq(Instant.parse("2026-01-01T03:00:00Z")), eq(Instant.parse("2026-02-01T03:00:00Z")));
  }

  @Test
  void recusaMesInvalidoFuturoOuAntigoDemais() {
    for (String mes : List.of("dezembro", "2027-01", "2025-12")) {
      assertThatThrownBy(() -> servico.doMes(mes)).isInstanceOf(IllegalArgumentException.class);
    }
  }
}
