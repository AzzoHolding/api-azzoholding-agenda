package br.com.phdigitalcode.azzo.agenda.pro.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantWhatsAppConfig;
import br.com.phdigitalcode.azzo.agenda.pro.security.EncryptionService;

class WhatsAppClientTest {

  private MockRestServiceServer server;
  private WhatsAppClient client;
  private EncryptionService encryptionService;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder();
    server = MockRestServiceServer.bindTo(builder).build();
    encryptionService = mock(EncryptionService.class);
    client = new WhatsAppClient(builder.build(), new ObjectMapper(), encryptionService, "v18.0");
  }

  private TenantWhatsAppConfig configComToken() {
    when(encryptionService.decrypt("enc-token")).thenReturn("plain-token");
    TenantWhatsAppConfig config = new TenantWhatsAppConfig();
    config.setTenantId(UUID.randomUUID());
    config.setWhatsappAccessTokenEnc("enc-token");
    config.setWhatsappPhoneNumberId("1234567890");
    return config;
  }

  @Test
  void contaVindaDaConexaoComAMetaVaiNoTextoENoTemplate() {
    TenantWhatsAppConfig config = configComToken();
    config.setWhatsappBusinessAccountId("waba-nova");
    config.setWhatsappTokenSource("EMBEDDED_CODE_EXCHANGE");
    for (int i = 0; i < 2; i++) {
      server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
          .andExpect(jsonPath("$.messaging_account_id").value("waba-nova"))
          .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.1\"}]}", MediaType.APPLICATION_JSON));
    }

    client.sendMessage(config, "5511999998888", "Ola!");
    client.enviarTemplate(config, "5511999998888", "lembrete", "pt_BR", java.util.List.of("Ana"));

    server.verify();
  }

  @Test
  void leOsCustosDaContaNaMeta() {
    TenantWhatsAppConfig config = configComToken();
    config.setWhatsappBusinessAccountId("waba");
    server.expect(requestTo("https://graph.facebook.com/v18.0/waba?fields=currency,pricing_analytics.start(100).end(200)"
            + ".granularity(DAILY).metric_types(COST,VOLUME).dimensions(PRICING_CATEGORY,PRICING_TYPE)"))
        .andExpect(header("Authorization", "Bearer plain-token"))
        .andRespond(withSuccess("""
            {"currency":"BRL","pricing_analytics":{"data":[{"data_points":[
              {"pricing_category":"UTILITY","pricing_type":"REGULAR","volume":2,"cost":0.08},
              {"pricing_category":"SERVICE","pricing_type":"FREE_CUSTOMER_SERVICE","volume":5}]}]},"id":"waba"}
            """, MediaType.APPLICATION_JSON));

    var custos = client.consultarCustos(config, java.time.Instant.ofEpochSecond(100), java.time.Instant.ofEpochSecond(200));

    assertThat(custos.moeda()).isEqualTo("BRL");
    assertThat(custos.pontos()).hasSize(2);
    assertThat(custos.pontos().get(0).valor()).isEqualByComparingTo("0.08");
    assertThat(custos.pontos().get(1).valor()).isNull();
    server.verify();
  }

  @Test
  void contaSemMovimentoNaMetaDevolveListaVazia() {
    TenantWhatsAppConfig config = configComToken();
    config.setWhatsappBusinessAccountId("waba");
    server.expect(method(HttpMethod.GET)).andRespond(withSuccess("{\"id\":\"waba\"}", MediaType.APPLICATION_JSON));

    assertThat(client.consultarCustos(config, java.time.Instant.EPOCH, java.time.Instant.now()).pontos()).isEmpty();
  }

  @Test
  void contaDigitadaAMaoNaoVaiNoEnvio() {
    TenantWhatsAppConfig config = configComToken();
    config.setWhatsappBusinessAccountId("waba-digitada");
    config.setWhatsappTokenSource("MANUAL");
    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andExpect(jsonPath("$.messaging_account_id").doesNotExist())
        .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.1\"}]}", MediaType.APPLICATION_JSON));

    client.sendMessage(config, "5511999998888", "Ola!");

    server.verify();
  }

  @Test
  void deveEnviarMensagemERetornarProviderMessageId() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Bearer plain-token"))
        .andRespond(withSuccess(
            "{\"messages\":[{\"id\":\"wamid.HBg\"}]}",
            MediaType.APPLICATION_JSON));

    String providerMessageId = client.sendMessage(config, "+55 (11) 99999-8888", "Ola!");

    assertThat(providerMessageId).isEqualTo("wamid.HBg");
    server.verify();
  }

  @Test
  void coexistenciaPedeASincronizacaoDoAppPeloSmbAppData() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/smb_app_data"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Bearer plain-token"))
        .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.sync_type").value("history"))
        .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.messaging_product").value("whatsapp"))
        .andRespond(withSuccess("{\"messaging_product\":\"whatsapp\",\"request_id\":\"r1\"}", MediaType.APPLICATION_JSON));

    client.sincronizarDadosDoApp(config, "history");

    server.verify();
  }

  @Test
  void deveNormalizarDestinoRemovendoCaracteresNaoNumericos() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.1\"}]}", MediaType.APPLICATION_JSON));

    client.sendMessage(config, "+55 (11) 99999-8888", "Ola!");

    server.verify();
  }

  @Test
  void deveLancarIllegalArgumentQuandoDestinoVazio() {
    TenantWhatsAppConfig config = configComToken();

    assertThatThrownBy(() -> client.sendMessage(config, "", "Ola!"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Destino do WhatsApp inválido");
  }

  @Test
  void deveLancarIllegalArgumentQuandoMensagemVazia() {
    TenantWhatsAppConfig config = configComToken();

    assertThatThrownBy(() -> client.sendMessage(config, "5511999998888", " "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Mensagem vazia");
  }

  @Test
  void deveLancarIllegalArgumentQuandoConfigNula() {
    assertThatThrownBy(() -> client.sendMessage(null, "5511999998888", "Ola"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Configuração de WhatsApp inválida");
  }

  @Test
  void deveLancarIllegalArgumentQuandoTokenNaoConfigurado() {
    TenantWhatsAppConfig config = new TenantWhatsAppConfig();
    config.setTenantId(UUID.randomUUID());
    config.setWhatsappAccessTokenEnc("");
    config.setWhatsappPhoneNumberId("1234567890");

    assertThatThrownBy(() -> client.sendMessage(config, "5511999998888", "Ola"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Token do WhatsApp não configurado para o tenant");
  }

  @Test
  void deveConverterRespostaComStatus401EmMensagemDeTokenNaoAutorizado() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
            .body("{\"error\":{\"message\":\"Invalid OAuth access token\"}}")
            .contentType(MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.sendMessage(config, "5511999998888", "Ola"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Token não autorizado")
        .hasMessageContaining("Invalid OAuth access token");
  }

  @Test
  void deveConverterErroGenericoDaMetaNaMensagemDeErro() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andRespond(withStatus(HttpStatus.BAD_REQUEST)
            .body("{\"error\":{\"message\":\"Recipient phone number not in allowed list\"}}")
            .contentType(MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.sendMessage(config, "5511999998888", "Ola"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Recipient phone number not in allowed list");
  }

  @Test
  void deveBuscarDetalhesDoNumeroDeTelefone() {
    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890"))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer plain-token"))
        .andRespond(withSuccess(
            "{\"id\":\"1234567890\",\"display_phone_number\":\"+55 11 99999-8888\",\"verified_name\":\"Salao X\"}",
            MediaType.APPLICATION_JSON));

    WhatsAppClient.PhoneNumberDetails details = client.fetchPhoneNumberDetails("plain-token", "1234567890");

    assertThat(details.id).isEqualTo("1234567890");
    assertThat(details.displayPhoneNumber).isEqualTo("+55 11 99999-8888");
    assertThat(details.verifiedName).isEqualTo("Salao X");
  }

  @Test
  void testConnectionRetornaTrueQuandoRespostaValida() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890"))
        .andRespond(withSuccess("{\"id\":\"1234567890\"}", MediaType.APPLICATION_JSON));

    assertThat(client.testConnection(config)).isTrue();
  }

  @Test
  void deveLancarIllegalArgumentQuandoAccessTokenAusenteNoFetch() {
    assertThatThrownBy(() -> client.fetchPhoneNumberDetails((String) null, "1234567890"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Token do WhatsApp não configurado para o tenant");
  }

  @Test
  void deveLancarIllegalArgumentQuandoPhoneNumberIdAusenteNoFetch() {
    assertThatThrownBy(() -> client.fetchPhoneNumberDetails("plain-token", " "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("phoneNumberId do WhatsApp não configurado para o tenant");
  }

  /**
   * Texto livre so e entregue dentro de 24h da ultima mensagem do CLIENTE; fora dessa janela a
   * Meta aceita, devolve o wamid e descarta. Confirmacao de cliente novo e sempre primeiro
   * contato, e so template chega.
   */
  @Test
  void deveEnviarTemplateComAsVariaveisNaOrdem() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Bearer plain-token"))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("\"type\":\"template\"")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("confirmacao_agendamento")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("pt_BR")))
        // A ordem e o que liga cada valor a {{1}}, {{2}}...: trocar duas posicoes manda o servico
        // no lugar do nome, e a Meta aceita sem reclamar.
        .andExpect(content().string(org.hamcrest.Matchers.containsString("Marina")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("Corte")))
        .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.TPL\"}]}", MediaType.APPLICATION_JSON));

    String providerMessageId =
        client.enviarTemplate(
            config, "5511999998888", "confirmacao_agendamento", "pt_BR",
            java.util.List.of("Marina", "Corte", "23/09", "14:00"));

    assertThat(providerMessageId).isEqualTo("wamid.TPL");
    server.verify();
  }

  /** Template sem variaveis nao pode mandar um `components` vazio: a Meta recusa. */
  @Test
  void templateSemVariaveisNaoMandaComponents() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("components"))))
        .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.HW\"}]}", MediaType.APPLICATION_JSON));

    client.enviarTemplate(config, "5511999998888", "hello_world", "en_US");

    server.verify();
  }

  /** Idioma vazio cai no padrao, e nao monta um template sem idioma que a Meta recusaria. */
  @Test
  void templateSemIdiomaUsaOPadrao() {
    TenantWhatsAppConfig config = configComToken();

    server.expect(requestTo("https://graph.facebook.com/v18.0/1234567890/messages"))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("en_US")))
        .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.HW\"}]}", MediaType.APPLICATION_JSON));

    client.enviarTemplate(config, "5511999998888", "hello_world", "  ");

    server.verify();
  }

  @Test
  void templateSemNomeNaoVaiParaAMeta() {
    TenantWhatsAppConfig config = configComToken();

    assertThatThrownBy(() -> client.enviarTemplate(config, "5511999998888", "  ", "pt_BR"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("template");
  }
}
