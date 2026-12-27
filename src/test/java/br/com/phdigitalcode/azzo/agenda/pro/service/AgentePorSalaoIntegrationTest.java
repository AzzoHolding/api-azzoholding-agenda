package br.com.phdigitalcode.azzo.agenda.pro.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import br.com.phdigitalcode.azzo.agenda.pro.dto.AgentePorSalaoDtos;
import br.com.phdigitalcode.azzo.agenda.pro.exception.ApiClientErrorException;

/** A chave por salao e o "CONFIRMAR" do lembrete contra um Postgres REAL, com o contexto inteiro do Spring de pe. */
@SpringBootTest(properties = {
    "app.audit.seal.enabled=false",
    "app.meta.app-secret=segredo-de-teste",
    "app.integration.agente-api.base-url=http://127.0.0.1:1",
    "app.integration.agente-api.chave=chave-de-teste",
    "app.pagamentos.consulta.initial-delay-ms=3600000"})
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AgentePorSalaoIntegrationTest {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4");

  @DynamicPropertySource
  static void banco(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=azzo_app");
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private ServicoAgentePorSalao servico;
  @Autowired private AtendimentoAutomatico atendimento;
  @Autowired private RespostaAoLembrete lembrete;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private WebApplicationContext contexto;

  private UUID salao;
  private UUID cliente;
  private UUID agendamento;

  @BeforeEach
  void preparar() {
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    salao = inserirComObrigatorias("tenants", Map.of());
    cliente = inserirComObrigatorias("clients", Map.of("tenant_id", salao));
    UUID profissional = inserirComObrigatorias("professionals", Map.of("tenant_id", salao));
    agendamento = inserirComObrigatorias("appointments", Map.of(
        "tenant_id", salao, "client_id", cliente, "professional_id", profissional,
        "date", LocalDate.now().plusDays(1), "start_time", "10:00", "end_time", "10:30", "status", "Pendente"));
  }

  @AfterEach
  void limpar() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void ligaDesligaEListaComTodoSalaoDesligadoDeInicio() {
    assertThat(item().agenteAtivo()).isFalse();
    assertThat(atendimento.agenteAtende(salao)).isFalse();

    assertThat(servico.alterar(salao, true).agenteAtivo()).isTrue();
    assertThat(item().agenteAtivo()).isTrue();
    assertThat(atendimento.agenteAtende(salao)).isTrue();

    servico.alterar(salao, false);
    assertThat(atendimento.agenteAtende(salao)).isFalse();
    assertThat(jdbc.queryForList(
        "SELECT action FROM audit_events WHERE tenant_id = ? AND action LIKE 'ADMIN_AGENTE_%' ORDER BY created_at", String.class, salao))
        .containsExactly("ADMIN_AGENTE_LIGADO", "ADMIN_AGENTE_DESLIGADO");
  }

  @Test
  void salaoQueNaoAgendaPeloChatNaoPodeSerLigado() {
    servico.alterar(salao, false);
    jdbc.update("UPDATE tenant_whatsapp_config SET can_schedule = false WHERE tenant_id = ?", salao);
    assertThatThrownBy(() -> servico.alterar(salao, true)).isInstanceOf(ApiClientErrorException.class);
    assertThatThrownBy(() -> servico.alterar(UUID.randomUUID(), true)).isInstanceOf(ApiClientErrorException.class);
  }

  @Test
  void simConfirmaAPresencaSoComLembreteEmAberto() {
    assertThat(lembrete.tentar(salao, cliente, "CONFIRMAR")).isEmpty();

    jdbc.update("INSERT INTO notifications (id, tenant_id, appointment_id, channel, destination, message, status, sent_at) "
        + "VALUES (?, ?, ?, 'WHATSAPP_REMINDER', '5511900000000', 'Lembrete', 'Enviado', ?)",
        UUID.randomUUID(), salao, agendamento, java.sql.Timestamp.from(Instant.now().minusSeconds(3600)));
    assertThat(lembrete.tentar(salao, cliente, "quero cancelar")).isEmpty();
    assertThat(lembrete.tentar(salao, UUID.randomUUID(), "CONFIRMAR")).isEmpty();
    assertThat(situacao()).isEqualTo("Pendente");

    assertThat(lembrete.tentar(salao, cliente, "Confirmar!")).hasValueSatisfying(r -> assertThat(r).startsWith("Presença confirmada"));
    assertThat(situacao()).isEqualTo("Confirmado");
  }

  @Test
  void simDepoisDeOutraMensagemDoSalaoNaoEDoLembrete() {
    jdbc.update("INSERT INTO notifications (id, tenant_id, appointment_id, channel, destination, message, status, sent_at) "
        + "VALUES (?, ?, ?, 'WHATSAPP_REMINDER', '5511900000000', 'Lembrete', 'Enviado', ?)",
        UUID.randomUUID(), salao, agendamento, java.sql.Timestamp.from(Instant.now().minusSeconds(3600)));
    mensagemDoSalao();
    assertThat(lembrete.tentar(salao, cliente, "sim")).isEmpty();
    assertThat(situacao()).isEqualTo("Pendente");
  }

  @Test
  void soASimInteiroConta() {
    for (String s : new String[] {"CONFIRMAR", "sim", "Sim, confirmo!", "ok", "👍", "Confirmado, obrigada"}) assertThat(RespostaAoLembrete.ehSim(s)).as(s).isTrue();
    for (String s : new String[] {"CANCELAR", "não", "sim, mas posso levar meu filho?", "quero remarcar", "", "😊"}) assertThat(RespostaAoLembrete.ehSim(s)).as(s).isFalse();
  }

  @Test
  void aRotaDaGestaoESoDeAdmin() throws Exception {
    MockMvc http = MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build();
    String rota = "/api/v1/admin/system/agente";
    http.perform(get(rota)).andExpect(status().is4xxClientError());
    http.perform(get(rota).with(user("dona").roles("OWNER"))).andExpect(status().isForbidden());
    http.perform(patch(rota + "/" + salao).with(user("dona").roles("OWNER"))
        .contentType(MediaType.APPLICATION_JSON).content("{\"ativo\":true}")).andExpect(status().isForbidden());
    assertThat(atendimento.agenteAtende(salao)).isFalse();

    http.perform(get(rota).with(user("staff").roles("ADMIN"))).andExpect(status().isOk())
        .andExpect(jsonPath("$.disponivel").value(true));
    http.perform(patch(rota + "/" + salao).with(user("staff").roles("ADMIN"))
        .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
    http.perform(patch(rota + "/" + salao).with(user("staff").roles("ADMIN"))
        .contentType(MediaType.APPLICATION_JSON).content("{\"ativo\":true}")).andExpect(status().isOk())
        .andExpect(jsonPath("$.agenteAtivo").value(true));
    assertThat(atendimento.agenteAtende(salao)).isTrue();
  }

  private AgentePorSalaoDtos.Item item() {
    AgentePorSalaoDtos.Lista l = servico.listar();
    assertThat(l.disponivel()).isTrue();
    return l.items().stream().filter(i -> i.tenantId().equals(salao.toString())).findFirst().orElseThrow();
  }

  private String situacao() {
    return jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, agendamento);
  }

  private void mensagemDoSalao() {
    UUID conversa = inserirComObrigatorias("chat_conversations", Map.of(
        "tenant_id", salao, "client_id", cliente, "channel", "WHATSAPP", "appointment_marker", "NAO_INICIADO"));
    inserirComObrigatorias("chat_messages", Map.of(
        "tenant_id", salao, "client_id", cliente, "conversation_id", conversa, "direction", "OUTBOUND", "status", "SENT",
        "expires_at", java.sql.Timestamp.from(Instant.now().plusSeconds(3600))));
  }

  /** Insere uma linha preenchendo so as colunas obrigatorias (as chaves estrangeiras nao importam aqui). */
  private UUID inserirComObrigatorias(String tabela, Map<String, Object> fixos) {
    UUID id = UUID.randomUUID();
    List<Map<String, Object>> colunas = jdbc.queryForList(
        "SELECT column_name, data_type FROM information_schema.columns WHERE table_schema = 'azzo_app' "
            + "AND table_name = ? AND is_nullable = 'NO' AND column_default IS NULL "
            + "AND is_identity = 'NO' AND is_generated = 'NEVER'", tabela);
    List<String> nomes = new ArrayList<>();
    List<Object> valores = new ArrayList<>();
    for (Map<String, Object> c : colunas) {
      String nome = (String) c.get("column_name");
      if (fixos.containsKey(nome)) continue;
      nomes.add(nome);
      valores.add(switch ((String) c.get("data_type")) {
        case "uuid" -> nome.equals("id") ? id : UUID.randomUUID();
        case "boolean" -> false;
        case "integer", "bigint", "smallint", "numeric" -> 0;
        case "timestamp with time zone", "timestamp without time zone" -> java.sql.Timestamp.from(Instant.now());
        case "date" -> java.sql.Date.valueOf(java.time.LocalDate.now());
        default -> nome + "-" + id.toString().substring(0, 8);
      });
    }
    if (!nomes.contains("id")) {
      nomes.add("id");
      valores.add(id);
    }
    fixos.forEach((k, v) -> {
      nomes.add(k);
      valores.add(v);
    });
    String sql = "INSERT INTO " + tabela + " (" + String.join(",", nomes) + ") VALUES ("
        + String.join(",", java.util.Collections.nCopies(nomes.size(), "?")) + ")";
    jdbc.execute((java.sql.Connection con) -> {
      try (var st = con.createStatement()) {
        st.execute("SET session_replication_role = replica");
      }
      try (var ps = con.prepareStatement(sql)) {
        for (int i = 0; i < valores.size(); i++) ps.setObject(i + 1, valores.get(i));
        ps.executeUpdate();
      } finally {
        try (var st = con.createStatement()) {
          st.execute("SET session_replication_role = origin");
        }
      }
      return null;
    });
    return id;
  }
}
