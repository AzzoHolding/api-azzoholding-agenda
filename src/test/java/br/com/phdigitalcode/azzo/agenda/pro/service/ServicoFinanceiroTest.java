package br.com.phdigitalcode.azzo.agenda.pro.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.com.phdigitalcode.azzo.agenda.pro.dto.request.ConciliacaoRequest;
import br.com.phdigitalcode.azzo.agenda.pro.dto.request.RecurringTransactionRequest;
import br.com.phdigitalcode.azzo.agenda.pro.dto.request.TransacaoRequest;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.ConciliacaoDoPeriodoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.ResumoFinanceiroResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.TransacaoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.entity.PeriodoDeConciliacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.RecurringTransaction;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantOperationalSettings;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Transacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TransactionCategory;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.MetodoPagamento;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.ModoDeConciliacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusConciliacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.TipoTransacao;
import br.com.phdigitalcode.azzo.agenda.pro.exception.ApiClientErrorException;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditService;
import br.com.phdigitalcode.azzo.agenda.pro.repository.PeriodoDeConciliacaoRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ProductCategoryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ProfissionalRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.RecurringTransactionRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantOperationalSettingsRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransacaoQueryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransacaoQueryRepository.SummaryTotals;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransacaoRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.UsuarioRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransactionCategoryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.security.AuthenticatedUser;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;

@ExtendWith(MockitoExtension.class)
class ServicoFinanceiroTest {

  private static final UUID TENANT_ID = UUID.randomUUID();
  private static final ZoneId ZONA_BR = ZoneId.of("America/Sao_Paulo");

  @Mock private TransacaoRepository transacaoRepository;
  @Mock private TransacaoQueryRepository transacaoQueryRepository;
  @Mock private TransactionCategoryRepository transactionCategoryRepository;
  @Mock private ProductCategoryRepository productCategoryRepository;
  @Mock private RecurringTransactionRepository recurringTransactionRepository;
  @Mock private ProfissionalRepository profissionalRepository;
  @Mock private ContextoTenant contextoTenant;
  @Mock private AuthenticatedUser authenticatedUser;
  @Mock private AuditService auditService;
  @Mock private CommissionService commissionService;
  @Mock private TravaFinanceira travaFinanceira;
  @Mock private TenantOperationalSettingsRepository tenantOperationalSettingsRepository;
  @Mock private PeriodoDeConciliacaoRepository periodoDeConciliacaoRepository;
  @Mock private UsuarioRepository usuarioRepository;

  private ServicoFinanceiro servicoFinanceiro;

  @BeforeEach
  void setUp() {
    servicoFinanceiro =
        new ServicoFinanceiro(
            transacaoRepository,
            transacaoQueryRepository,
            transactionCategoryRepository,
            productCategoryRepository,
            recurringTransactionRepository,
            profissionalRepository,
            contextoTenant,
            authenticatedUser,
            auditService,
            commissionService,
            travaFinanceira,
            tenantOperationalSettingsRepository,
            periodoDeConciliacaoRepository,
            usuarioRepository);
  }

  private void salaoConciliaPor(ModoDeConciliacao modo) {
    TenantOperationalSettings config = new TenantOperationalSettings();
    config.setReconciliationMode(modo);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(tenantOperationalSettingsRepository.findById(TENANT_ID)).thenReturn(Optional.of(config));
  }

  @Test
  @DisplayName("Modo individual nao concilia por periodo")
  void modoIndividualRecusaPeriodo() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);

    assertThatThrownBy(() -> servicoFinanceiro.conciliarPeriodo("2026-10"))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("lançamento a lançamento");
  }

  @Test
  @DisplayName("Dia em curso e recusado")
  void diaEmCursoRecusado() {
    salaoConciliaPor(ModoDeConciliacao.DAILY);
    String hoje = LocalDate.now(ZONA_BR).toString();

    assertThatThrownBy(() -> servicoFinanceiro.conciliarPeriodo(hoje))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("já encerrado");
  }

  @Test
  @DisplayName("Mes futuro e recusado")
  void mesFuturoRecusado() {
    salaoConciliaPor(ModoDeConciliacao.MONTHLY);
    String proximo = YearMonth.now(ZONA_BR).plusMonths(1).toString();

    assertThatThrownBy(() -> servicoFinanceiro.conciliarPeriodo(proximo))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("até hoje");
  }

  @Test
  @DisplayName("Formato de periodo errado para o modo e recusado")
  void periodoDeOutroFormatoRecusado() {
    salaoConciliaPor(ModoDeConciliacao.DAILY);

    assertThatThrownBy(() -> servicoFinanceiro.conciliarPeriodo("2026-10"))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("Informe o dia");
  }

  @Test
  @DisplayName("Sem pendente nao gera conciliacao")
  void semPendenteNaoGeraConciliacao() {
    salaoConciliaPor(ModoDeConciliacao.MONTHLY);

    assertThatThrownBy(() -> servicoFinanceiro.conciliarPeriodo("2026-09"))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("Não há lançamento pendente");
    verify(periodoDeConciliacaoRepository, never()).saveAndFlush(any());
  }

  @Test
  @DisplayName("Mes encerrado vai ate o fim do mes, concilia os pendentes e nao mexe nos divergentes")
  void mesEncerradoConciliaPendentes() {
    salaoConciliaPor(ModoDeConciliacao.MONTHLY);
    Transacao pendente = new Transacao();
    pendente.setId(UUID.randomUUID());
    Transacao divergente = new Transacao();
    divergente.setReconciliationStatus(StatusConciliacao.DIVERGENT);
    when(transacaoRepository.listarDoPeriodoPorConciliacao(
            eq(TENANT_ID), eq(StatusConciliacao.PENDING), any(), any()))
        .thenReturn(List.of(pendente));
    when(transacaoRepository.listarDoPeriodoPorConciliacao(
            eq(TENANT_ID), eq(StatusConciliacao.DIVERGENT), any(), any()))
        .thenReturn(List.of(divergente));

    ConciliacaoDoPeriodoResponse resposta = servicoFinanceiro.conciliarPeriodo("2026-09");

    assertThat(resposta.reconciled).isEqualTo(1);
    assertThat(resposta.divergent).isEqualTo(1);
    assertThat(resposta.startsAt)
        .isEqualTo(LocalDate.of(2026, 9, 1).atStartOfDay(ZONA_BR).toInstant());
    assertThat(resposta.endsAt)
        .isEqualTo(LocalDate.of(2026, 10, 1).atStartOfDay(ZONA_BR).toInstant());
    assertThat(pendente.getReconciliationStatus()).isEqualTo(StatusConciliacao.RECONCILED);
    assertThat(pendente.isReconciled()).isTrue();
    assertThat(pendente.getReconciliationNote())
        .isEqualTo("Conciliação de 01/09/2026 a 30/09/2026");
    assertThat(divergente.getReconciliationStatus()).isEqualTo(StatusConciliacao.DIVERGENT);
    // O lancamento fica ligado ao grupo que o conciliou.
    assertThat(pendente.getReconciliationPeriodId()).isNotNull();
    assertThat(pendente.getReconciliationPeriodId().toString()).isEqualTo(resposta.id);
    verify(periodoDeConciliacaoRepository).saveAndFlush(any());
  }

  @Test
  @DisplayName("Reabrir tira o lancamento do grupo da conciliacao")
  void reabrirTiraDoGrupo() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    UUID id = UUID.randomUUID();
    Transacao t = new Transacao();
    t.setId(id);
    t.setTenantId(TENANT_ID);
    t.setReconciliationStatus(StatusConciliacao.RECONCILED);
    t.setReconciled(true);
    t.setReconciliationPeriodId(UUID.randomUUID());
    when(transacaoRepository.findAtivaByIdAndTenant(id, TENANT_ID)).thenReturn(Optional.of(t));
    ConciliacaoRequest pedido = new ConciliacaoRequest();
    pedido.status = "PENDING";
    pedido.reason = "extrato errado";

    servicoFinanceiro.definirConciliacao(id, pedido);

    assertThat(t.getReconciliationPeriodId()).isNull();
  }

  @Test
  @DisplayName("Conciliacao de outro salao nao abre")
  void conciliacaoDeOutroSalaoNaoAbre() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    UUID id = UUID.randomUUID();

    assertThatThrownBy(() -> servicoFinanceiro.lancamentosDaConciliacao(id))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("não encontrada");
    verify(transacaoRepository, never()).listarDaConciliacao(any(), any());
  }

  @Test
  @DisplayName("Mes em curso vai ate agora e comeca onde a conciliacao anterior terminou")
  void mesEmCursoContinuaDaAnterior() {
    salaoConciliaPor(ModoDeConciliacao.MONTHLY);
    YearMonth mes = YearMonth.now(ZONA_BR);
    Instant inicioDoMes = mes.atDay(1).atStartOfDay(ZONA_BR).toInstant();
    Instant fimDaAnterior = Instant.now().minusSeconds(60);
    PeriodoDeConciliacao anterior = new PeriodoDeConciliacao();
    anterior.setEndsAt(fimDaAnterior);
    when(periodoDeConciliacaoRepository
            .findFirstByTenantIdAndEndsAtGreaterThanAndEndsAtLessThanEqualOrderByEndsAtDesc(
                eq(TENANT_ID), eq(inicioDoMes), any()))
        .thenReturn(Optional.of(anterior));
    Instant antes = Instant.now();

    ConciliacaoDoPeriodoResponse previa = servicoFinanceiro.previaDoPeriodo(mes.toString());

    assertThat(previa.startsAt).isEqualTo(fimDaAnterior);
    assertThat(previa.endsAt).isAfterOrEqualTo(antes);
    // Lancamento atrasado entra: os pendentes contam desde o inicio do mes.
    verify(transacaoRepository)
        .listarDoPeriodoPorConciliacao(
            eq(TENANT_ID), eq(StatusConciliacao.PENDING), eq(inicioDoMes), any());
  }

  @Test
  @DisplayName("No modo por periodo, pendente nao concilia sozinho, mas divergente sim")
  void modoPorPeriodoSoResolveDivergenciaUmAUm() {
    salaoConciliaPor(ModoDeConciliacao.DAILY);
    UUID id = UUID.randomUUID();
    Transacao t = new Transacao();
    t.setId(id);
    t.setTenantId(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(id, TENANT_ID)).thenReturn(Optional.of(t));
    ConciliacaoRequest pedido = new ConciliacaoRequest();
    pedido.status = "RECONCILED";

    assertThatThrownBy(() -> servicoFinanceiro.definirConciliacao(id, pedido))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("por período");

    t.setReconciliationStatus(StatusConciliacao.DIVERGENT);
    servicoFinanceiro.definirConciliacao(id, pedido);
    assertThat(t.getReconciliationStatus()).isEqualTo(StatusConciliacao.RECONCILED);
  }

  @Test
  @DisplayName("Resumo devolve saldo = receitas - despesas")
  void resumoCalculaSaldo() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoQueryRepository.summarizeFiltered(any()))
        .thenReturn(new SummaryTotals(new BigDecimal("1500.00"), new BigDecimal("430.50")));
    when(transacaoQueryRepository.countByReconciliationStatus(any()))
        .thenReturn(new TransacaoQueryRepository.ReconciliationCounts(7, 3, 2));

    ResumoFinanceiroResponse resumo =
        servicoFinanceiro.resumo(null, null, null, null, null, null, null, null, null);

    assertThat(resumo.totalIncome).isEqualByComparingTo("1500.00");
    assertThat(resumo.totalExpenses).isEqualByComparingTo("430.50");
    assertThat(resumo.balance).isEqualByComparingTo("1069.50");
    assertThat(resumo.pendingCount).isEqualTo(7);
    assertThat(resumo.reconciledCount).isEqualTo(3);
    assertThat(resumo.divergentCount).isEqualTo(2);
  }

  @Test
  @DisplayName("Resumo e lista usam o mesmo filtro, com a busca por descricao e a aba de conciliacao")
  void resumoELListaUsamOMesmoFiltro() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoQueryRepository.summarizeFiltered(any()))
        .thenReturn(new SummaryTotals(BigDecimal.ZERO, BigDecimal.ZERO));
    when(transacaoQueryRepository.countByReconciliationStatus(any()))
        .thenReturn(new TransacaoQueryRepository.ReconciliationCounts(0, 0, 0));

    servicoFinanceiro.resumo(null, null, null, null, null, null, false, "corte", null);
    servicoFinanceiro.listar(null, null, null, null, null, null, false, "corte", null, 0, 50);

    ArgumentCaptor<TransacaoQueryRepository.TransacaoFilter> doResumo =
        ArgumentCaptor.forClass(TransacaoQueryRepository.TransacaoFilter.class);
    ArgumentCaptor<TransacaoQueryRepository.TransacaoFilter> daLista =
        ArgumentCaptor.forClass(TransacaoQueryRepository.TransacaoFilter.class);
    verify(transacaoQueryRepository).summarizeFiltered(doResumo.capture());
    verify(transacaoQueryRepository).countFiltered(daLista.capture());
    assertThat(doResumo.getValue()).isEqualTo(daLista.getValue());
    assertThat(doResumo.getValue().q()).isEqualTo("corte");
    assertThat(doResumo.getValue().reconciled()).isFalse();
  }

  @Test
  @DisplayName("Criar transacao resolve/reaproveita a categoria pelo nome e persiste os valores")
  void criarTransacaoReaproveitaCategoria() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    TransactionCategory categoriaExistente = categoria("Vendas");
    when(transactionCategoryRepository.findByTenantAndName(TENANT_ID, "Vendas"))
        .thenReturn(Optional.of(categoriaExistente));
    stubPersistenciaDeTransacao();

    TransacaoRequest req = new TransacaoRequest();
    req.type = "income";
    req.category = "Vendas";
    req.description = "  Venda de shampoo  ";
    req.amount = new BigDecimal("59.9");
    req.paymentMethod = "pix";
    req.date = "2026-03-20";

    TransacaoResponse response = servicoFinanceiro.criar(req);

    ArgumentCaptor<Transacao> captor = ArgumentCaptor.forClass(Transacao.class);
    verify(transacaoRepository).save(captor.capture());
    Transacao salva = captor.getValue();

    assertThat(salva.getTenantId()).isEqualTo(TENANT_ID);
    assertThat(salva.getType()).isEqualTo(TipoTransacao.INCOME);
    assertThat(salva.getPaymentMethod()).isEqualTo(MetodoPagamento.PIX);
    assertThat(salva.getDescription()).isEqualTo("Venda de shampoo");
    assertThat(salva.getAmount()).isEqualByComparingTo("59.90");
    assertThat(salva.getCategoryId()).isEqualTo(categoriaExistente.getId());
    verify(transactionCategoryRepository, never()).save(any());

    assertThat(response.type).isEqualTo("INCOME");
    assertThat(response.category).isEqualTo("Vendas");
  }

  @Test
  @DisplayName("Sem profissional vinculado, criar transacao nao registra comissao de produto")
  void criarSemProfissionalNaoGeraComissao() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transactionCategoryRepository.findByTenantAndName(TENANT_ID, "Vendas"))
        .thenReturn(Optional.of(categoria("Vendas")));
    when(productCategoryRepository.findByTenantAndName(TENANT_ID, "Cosmeticos"))
        .thenReturn(Optional.of(productCategory("Cosmeticos")));
    stubPersistenciaDeTransacao();

    TransacaoRequest req = new TransacaoRequest();
    req.type = "INCOME";
    req.category = "Vendas";
    req.description = "Venda";
    req.amount = new BigDecimal("10.00");
    req.paymentMethod = "CASH";
    req.date = "2026-03-20";
    req.productCategory = "Cosmeticos";

    servicoFinanceiro.criar(req);

    verify(commissionService, never())
        .registerProductCommissionIfApplicable(
            any(), any(), any(), any(), anyString(), anyLong(), any(), anyString());
  }

  @Test
  @DisplayName("FIN-009: profissional de outro salao e recusado e nao gera comissao")
  void profissionalDeOutroSalaoERecusado() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    UUID deOutroSalao = UUID.randomUUID();
    when(profissionalRepository.findByIdAndTenantId(deOutroSalao, TENANT_ID)).thenReturn(Optional.empty());

    TransacaoRequest req = new TransacaoRequest();
    req.type = "INCOME";
    req.category = "Vendas";
    req.amount = new BigDecimal("500.00");
    req.paymentMethod = "CASH";
    req.date = "2026-03-20";
    req.professionalId = deOutroSalao.toString();
    req.productCategory = "Cosmeticos";

    assertThatThrownBy(() -> servicoFinanceiro.criar(req))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("Profissional não encontrado");
    verify(transacaoRepository, never()).save(any());
    verify(commissionService, never())
        .registerProductCommissionIfApplicable(
            any(), any(), any(), any(), any(), anyLong(), any(), any());
  }

  @Test
  @DisplayName("amount zero ou negativo e rejeitado com a mensagem do original")
  void amountInvalido() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    // A resolucao da categoria acontece antes da validacao do amount no fluxo original.
    when(transactionCategoryRepository.findByTenantAndName(TENANT_ID, "Vendas"))
        .thenReturn(Optional.of(categoria("Vendas")));

    TransacaoRequest req = new TransacaoRequest();
    req.type = "INCOME";
    req.category = "Vendas";
    req.description = "Venda";
    req.amount = BigDecimal.ZERO;
    req.paymentMethod = "CASH";
    req.date = "2026-03-20";

    assertThatThrownBy(() -> servicoFinanceiro.criar(req))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("amount deve ser maior que zero");
  }

  @Test
  @DisplayName("Deletar aplica soft delete (deletedAt/deletedBy), sem remover a linha")
  void deletarAplicaSoftDelete() {
    UUID transacaoId = UUID.randomUUID();
    UUID usuarioId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);

    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));
    when(authenticatedUser.idOuNulo()).thenReturn(usuarioId);

    servicoFinanceiro.deletar(transacaoId);

    assertThat(transacao.getDeletedAt()).isNotNull();
    assertThat(transacao.getDeletedBy()).isEqualTo(usuarioId);
    verify(transacaoRepository, never()).delete(any());
    verify(transacaoRepository, never()).deleteById(any());
  }

  @Test
  @DisplayName("Transacao inexistente devolve 404 (equivalente ao NotFoundException do JAX-RS)")
  void transacaoInexistenteDevolve404() {
    UUID transacaoId = UUID.randomUUID();
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> servicoFinanceiro.deletar(transacaoId))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessage("Transação não encontrada")
        .extracting(e -> ((ApiClientErrorException) e).getStatus())
        .isEqualTo(404);
  }

  @Test
  @DisplayName("Conciliar com estado explicito: repetir o pedido nao desconcilia nem gera outro evento")
  void definirConciliacaoEIdempotente() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    servicoFinanceiro.definirConciliacao(transacaoId, pedido("RECONCILED", null));
    Instant primeira = transacao.getReconciledAt();
    TransacaoResponse segunda = servicoFinanceiro.definirConciliacao(transacaoId, pedido("RECONCILED", null));

    assertThat(segunda.reconciled).isTrue();
    assertThat(transacao.getReconciledAt()).isEqualTo(primeira);
    verify(auditService, org.mockito.Mockito.times(1)).recordSuccess(any());
  }

  @Test
  @DisplayName("Conciliar nao mexe em valor, data, tipo nem forma: o saldo nao muda")
  void conciliarNaoMexeNoDinheiro() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    BigDecimal valor = transacao.getAmount();
    Instant data = transacao.getDate();
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    servicoFinanceiro.definirConciliacao(transacaoId, pedido("RECONCILED", null));
    servicoFinanceiro.definirConciliacao(transacaoId, pedido("PENDING", "Valor no extrato diferente"));

    assertThat(transacao.getAmount()).isEqualByComparingTo(valor);
    assertThat(transacao.getDate()).isEqualTo(data);
    assertThat(transacao.getType()).isEqualTo(TipoTransacao.INCOME);
    assertThat(transacao.getPaymentMethod()).isEqualTo(MetodoPagamento.CASH);
    assertThat(transacao.isReconciled()).isFalse();
    assertThat(transacao.getReconciledAt()).isNull();
    verify(transacaoRepository, never()).save(any());
  }

  @Test
  @DisplayName("Reabrir a conciliacao sem justificativa e recusado com 400")
  void reabrirExigeJustificativa() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    transacao.setReconciled(true);
    transacao.setReconciledAt(Instant.now());
    transacao.setReconciliationStatus(StatusConciliacao.RECONCILED);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    assertThatThrownBy(() -> servicoFinanceiro.definirConciliacao(transacaoId, pedido("PENDING", "   ")))
        .isInstanceOf(ApiClientErrorException.class)
        .extracting(e -> ((ApiClientErrorException) e).getStatus())
        .isEqualTo(400);
    assertThat(transacao.isReconciled()).isTrue();
  }

  @Test
  @DisplayName("Lancamento conciliado nao se exclui: 409 e nada muda")
  void excluirConciliadoDevolve409() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    transacao.setReconciled(true);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    assertThatThrownBy(() -> servicoFinanceiro.deletar(transacaoId))
        .isInstanceOf(ApiClientErrorException.class)
        .extracting(e -> ((ApiClientErrorException) e).getStatus())
        .isEqualTo(409);
    assertThat(transacao.getDeletedAt()).isNull();
  }

  @Test
  @DisplayName("Lancamento conciliado nao se edita: 409 e o valor fica")
  void editarConciliadoDevolve409() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    transacao.setReconciled(true);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    TransacaoRequest req = new TransacaoRequest();
    req.type = "income";
    req.category = "Vendas";
    req.description = "Outra";
    req.amount = new BigDecimal("999.00");
    req.paymentMethod = "pix";
    req.date = "2026-03-20";

    assertThatThrownBy(() -> servicoFinanceiro.atualizar(transacaoId, req))
        .isInstanceOf(ApiClientErrorException.class)
        .extracting(e -> ((ApiClientErrorException) e).getStatus())
        .isEqualTo(409);
    assertThat(transacao.getAmount()).isEqualByComparingTo("100.00");
  }

  @Test
  @DisplayName("Divergencia guarda o texto e o valor do extrato, sem mexer no valor do lancamento")
  void marcarDivergencia() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    ConciliacaoRequest divergencia = pedido("DIVERGENT", "Extrato mostra R$ 95,00");
    divergencia.statementAmount = new BigDecimal("95.00");
    TransacaoResponse resposta = servicoFinanceiro.definirConciliacao(transacaoId, divergencia);

    assertThat(resposta.reconciliationStatus).isEqualTo("DIVERGENT");
    assertThat(resposta.reconciled).isFalse();
    assertThat(resposta.reconciliationNote).isEqualTo("Extrato mostra R$ 95,00");
    assertThat(resposta.statementAmount).isEqualByComparingTo("95.00");
    assertThat(transacao.getAmount()).isEqualByComparingTo("100.00");
    assertThat(transacao.getReconciledAt()).isNull();
  }

  @Test
  @DisplayName("Divergencia sem descricao e recusada com 400")
  void divergenciaExigeDescricao() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    assertThatThrownBy(
            () -> servicoFinanceiro.definirConciliacao(transacaoId, pedido("DIVERGENT", null)))
        .isInstanceOf(ApiClientErrorException.class)
        .extracting(e -> ((ApiClientErrorException) e).getStatus())
        .isEqualTo(400);
    assertThat(transacao.getReconciliationStatus()).isEqualTo(StatusConciliacao.PENDING);
  }

  @Test
  @DisplayName("Conciliar um divergente limpa o valor do extrato e reabrir limpa a anotacao")
  void resolverDivergencia() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    transacao.setReconciliationStatus(StatusConciliacao.DIVERGENT);
    transacao.setReconciliationNote("Faltou no extrato");
    transacao.setStatementAmount(new BigDecimal("95.00"));
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    servicoFinanceiro.definirConciliacao(transacaoId, pedido("RECONCILED", "Banco corrigiu"));
    assertThat(transacao.isReconciled()).isTrue();
    assertThat(transacao.getStatementAmount()).isNull();
    assertThat(transacao.getReconciliationNote()).isEqualTo("Banco corrigiu");

    servicoFinanceiro.definirConciliacao(transacaoId, pedido("PENDING", "Conferir de novo"));
    assertThat(transacao.getReconciliationStatus()).isEqualTo(StatusConciliacao.PENDING);
    assertThat(transacao.getReconciliationNote()).isNull();
    assertThat(transacao.getReconciledBy()).isNull();
  }

  @Test
  @DisplayName("Pedido sem situacao ou com situacao invalida e recusado com 400")
  void situacaoInvalida() {
    UUID transacaoId = UUID.randomUUID();

    assertThatThrownBy(() -> servicoFinanceiro.definirConciliacao(transacaoId, pedido("TALVEZ", null)))
        .isInstanceOf(ApiClientErrorException.class)
        .extracting(e -> ((ApiClientErrorException) e).getStatus())
        .isEqualTo(400);
    assertThatThrownBy(() -> servicoFinanceiro.definirConciliacao(transacaoId, new ConciliacaoRequest()))
        .isInstanceOf(ApiClientErrorException.class)
        .extracting(e -> ((ApiClientErrorException) e).getStatus())
        .isEqualTo(400);
  }

  @Test
  @DisplayName("A forma anterior {reconciled: true} continua valendo enquanto a tela nova nao sobe")
  void formaAnteriorDoPedido() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    ConciliacaoRequest antigo = new ConciliacaoRequest();
    antigo.reconciled = true;
    servicoFinanceiro.definirConciliacao(transacaoId, antigo);

    assertThat(transacao.getReconciliationStatus()).isEqualTo(StatusConciliacao.RECONCILED);
    assertThat(transacao.isReconciled()).isTrue();
  }

  @Test
  @DisplayName("Lancamento divergente continua editavel: e assim que se corrige")
  void divergenteNaoTravaEdicao() {
    UUID transacaoId = UUID.randomUUID();
    Transacao transacao = transacaoExistente(transacaoId);
    transacao.setReconciliationStatus(StatusConciliacao.DIVERGENT);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(transacao));

    servicoFinanceiro.deletar(transacaoId);

    assertThat(transacao.getDeletedAt()).isNotNull();
  }

  @Test
  @DisplayName("Duplicidade: lancamento automatico so compara com os manuais; manual compara com todos")
  void duplicidadeSoComparaManualQuandoAutomatico() {
    UUID comandaId = UUID.randomUUID();
    UUID manualId = UUID.randomUUID();
    Transacao automatico = transacaoExistente(comandaId);
    automatico.setComandaId(UUID.randomUUID());
    Transacao manual = transacaoExistente(manualId);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(comandaId, TENANT_ID))
        .thenReturn(Optional.of(automatico));
    when(transacaoRepository.findAtivaByIdAndTenant(manualId, TENANT_ID))
        .thenReturn(Optional.of(manual));
    when(transacaoQueryRepository.listPossibleDuplicates(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(List.of());

    servicoFinanceiro.possiveisDuplicidades(comandaId);
    servicoFinanceiro.possiveisDuplicidades(manualId);

    verify(transacaoQueryRepository).listPossibleDuplicates(eq(automatico), any(), any(), eq(true), eq(10));
    verify(transacaoQueryRepository).listPossibleDuplicates(eq(manual), any(), any(), eq(false), eq(10));
  }

  @Test
  @DisplayName("Renomear categoria para um nome ja usado por outra categoria e bloqueado")
  void renomearCategoriaDuplicada() {
    UUID id = UUID.randomUUID();
    TransactionCategory alvo = categoria("Antiga");
    alvo.setId(id);
    TransactionCategory outra = categoria("Nova");

    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transactionCategoryRepository.findByIdAndTenantId(id, TENANT_ID)).thenReturn(Optional.of(alvo));
    when(transactionCategoryRepository.findByTenantAndName(TENANT_ID, "Nova")).thenReturn(Optional.of(outra));

    assertThatThrownBy(() -> servicoFinanceiro.renomearCategoria(id, "Nova"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Já existe uma categoria com este nome");

    assertThat(alvo.getName()).isEqualTo("Antiga");
  }

  @Test
  @DisplayName("MONTHLY exige dayOfMonth entre 1 e 28")
  void recorrenteMensalExigeDiaValido() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);

    RecurringTransactionRequest req = new RecurringTransactionRequest();
    req.type = "EXPENSE";
    req.description = "Aluguel";
    req.amount = new BigDecimal("2500.00");
    req.paymentMethod = "PIX";
    req.frequency = "MONTHLY";
    req.dayOfMonth = 31;

    assertThatThrownBy(() -> servicoFinanceiro.criarRecorrente(req))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Para recorrencia MONTHLY, informe dayOfMonth entre 1 e 28");
  }

  @Test
  @DisplayName("Geracao de recorrentes so cria lancamento no dia do mes configurado")
  void recorrenteMensalSoGeraNoDiaCerto() {
    LocalDate hoje = LocalDate.now(ZONA_BR);
    RecurringTransaction noDia = recorrenteMensal((short) hoje.getDayOfMonth());
    RecurringTransaction outroDia =
        recorrenteMensal((short) (hoje.getDayOfMonth() == 1 ? 2 : hoje.getDayOfMonth() - 1));

    when(recurringTransactionRepository.findByActiveTrue()).thenReturn(List.of(noDia, outroDia));
    when(transacaoRepository.existsByRecurringInPeriod(
            eq(TENANT_ID), eq(noDia.getId()), any(Instant.class), any(Instant.class)))
        .thenReturn(false);

    servicoFinanceiro.gerarLancamentosRecorrentes();

    ArgumentCaptor<Transacao> captor = ArgumentCaptor.forClass(Transacao.class);
    verify(transacaoRepository).save(captor.capture());
    Transacao gerada = captor.getValue();

    assertThat(gerada.getRecurringId()).isEqualTo(noDia.getId());
    assertThat(gerada.getSource()).isEqualTo("RECURRING");
    assertThat(gerada.getAmount()).isEqualByComparingTo("2500.00");
    assertThat(gerada.getDate()).isEqualTo(hoje.atStartOfDay(ZONA_BR).toInstant());
  }

  @Test
  @DisplayName("Geracao de recorrentes e idempotente: nao duplica no mesmo dia")
  void recorrenteEhIdempotente() {
    LocalDate hoje = LocalDate.now(ZONA_BR);
    RecurringTransaction template = recorrenteMensal((short) hoje.getDayOfMonth());

    when(recurringTransactionRepository.findByActiveTrue()).thenReturn(List.of(template));
    when(transacaoRepository.existsByRecurringInPeriod(
            eq(TENANT_ID), eq(template.getId()), any(Instant.class), any(Instant.class)))
        .thenReturn(true);

    servicoFinanceiro.gerarLancamentosRecorrentes();

    verify(transacaoRepository, never()).save(any());
  }

  // ─── helpers ─────────────────────────────────────────────────────────────

  /**
   * O {@code @PrePersist} que gera o UUID so roda contra um EntityManager real; com repositorio
   * mockado, o id precisa ser atribuido aqui para que {@code toResponse} consiga montar a resposta.
   */
  private void stubPersistenciaDeTransacao() {
    when(transacaoRepository.save(any(Transacao.class)))
        .thenAnswer(
            invocation -> {
              Transacao t = invocation.getArgument(0);
              if (t.getId() == null) t.setId(UUID.randomUUID());
              return t;
            });
  }

  private br.com.phdigitalcode.azzo.agenda.pro.entity.ProductCategory productCategory(String nome) {
    br.com.phdigitalcode.azzo.agenda.pro.entity.ProductCategory c =
        new br.com.phdigitalcode.azzo.agenda.pro.entity.ProductCategory();
    c.setId(UUID.randomUUID());
    c.setTenantId(TENANT_ID);
    c.setName(nome);
    return c;
  }

  private TransactionCategory categoria(String nome) {
    TransactionCategory c = new TransactionCategory();
    c.setId(UUID.randomUUID());
    c.setTenantId(TENANT_ID);
    c.setName(nome);
    return c;
  }

  private ConciliacaoRequest pedido(String status, String justificativa) {
    ConciliacaoRequest pedido = new ConciliacaoRequest();
    pedido.status = status;
    pedido.reason = justificativa;
    return pedido;
  }

  private Transacao transacaoExistente(UUID id) {
    Transacao t = new Transacao();
    t.setId(id);
    t.setTenantId(TENANT_ID);
    t.setType(TipoTransacao.INCOME);
    t.setCategoryId(UUID.randomUUID());
    t.setDescription("Receita");
    t.setAmount(new BigDecimal("100.00"));
    t.setPaymentMethod(MetodoPagamento.CASH);
    t.setDate(Instant.now());
    return t;
  }

  private RecurringTransaction recorrenteMensal(short dayOfMonth) {
    RecurringTransaction rt = new RecurringTransaction();
    rt.setId(UUID.randomUUID());
    rt.setTenantId(TENANT_ID);
    rt.setType(TipoTransacao.EXPENSE);
    rt.setCategoryId(UUID.randomUUID());
    rt.setDescription("Aluguel");
    rt.setAmount(new BigDecimal("2500.00"));
    rt.setPaymentMethod(MetodoPagamento.PIX);
    rt.setFrequency("MONTHLY");
    rt.setDayOfMonth(dayOfMonth);
    rt.setActive(true);
    return rt;
  }

  // ─── Travas do dinheiro conferido (2026-09-16) ─────────────────────────────

  /**
   * A fraude que isto fecha: a comanda lanca R$ 200 em dinheiro hoje, alguem muda a data para 2031
   * (ou exclui), o esperado de hoje cai R$ 200 e o caixa bate com o dinheiro fora da gaveta.
   */
  @Test
  @DisplayName("Lancamento que veio de comanda nao se edita")
  void lancamentoDeComandaNaoSeEdita() {
    UUID transacaoId = UUID.randomUUID();
    Transacao daComanda = transacaoExistente(transacaoId);
    daComanda.setComandaId(UUID.randomUUID());
    Instant dataOriginal = daComanda.getDate();
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(daComanda));

    TransacaoRequest req = new TransacaoRequest();
    req.type = "income";
    req.category = "Vendas";
    req.amount = new BigDecimal("200");
    req.paymentMethod = "cash";
    req.date = "2031-01-01";

    assertThatThrownBy(() -> servicoFinanceiro.atualizar(transacaoId, req))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("veio de uma comanda");
    assertThat(daComanda.getDate()).isEqualTo(dataOriginal);
    verify(travaFinanceira)
        .registrarTentativaBloqueada(
            eq(TENANT_ID), eq("FINANCE_TRANSACTION_UPDATE"), eq("TRANSACTION"),
            eq(transacaoId.toString()), any(), anyString());
  }

  @Test
  @DisplayName("Lancamento que veio de comanda nao se exclui")
  void lancamentoDeComandaNaoSeExclui() {
    UUID transacaoId = UUID.randomUUID();
    Transacao daComanda = transacaoExistente(transacaoId);
    daComanda.setComandaId(UUID.randomUUID());
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(daComanda));

    assertThatThrownBy(() -> servicoFinanceiro.deletar(transacaoId))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("estorna a comanda");
    assertThat(daComanda.getDeletedAt()).isNull();
  }

  @Test
  @DisplayName("Dia com caixa fechado: a exclusao nao acontece")
  void diaFechadoImpedeExclusao() {
    UUID transacaoId = UUID.randomUUID();
    Transacao manual = transacaoExistente(transacaoId);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transacaoRepository.findAtivaByIdAndTenant(transacaoId, TENANT_ID))
        .thenReturn(Optional.of(manual));
    doThrow(new IllegalArgumentException("O caixa de 01/01/2026 ja foi fechado"))
        .when(travaFinanceira)
        .exigirDiaAberto(eq(TENANT_ID), any(), eq("FINANCE_TRANSACTION_DELETE"), anyString(), anyString(), isNull());

    assertThatThrownBy(() -> servicoFinanceiro.deletar(transacaoId))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ja foi fechado");
    assertThat(manual.getDeletedAt()).isNull();
  }

  @Test
  @DisplayName("Criar passa pelas travas de data e de dia fechado ANTES de gravar")
  void criarPassaPelasTravas() {
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(TENANT_ID);
    when(transactionCategoryRepository.findByTenantAndName(TENANT_ID, "Vendas"))
        .thenReturn(Optional.of(categoria("Vendas")));
    doThrow(new IllegalArgumentException("Data do lancamento muito distante"))
        .when(travaFinanceira)
        .exigirDataDeLancamentoManual(eq(TENANT_ID), any(), eq("FINANCE_TRANSACTION_CREATE"), isNull(), any());

    TransacaoRequest req = new TransacaoRequest();
    req.type = "expense";
    req.category = "Vendas";
    req.amount = new BigDecimal("200");
    req.paymentMethod = "cash";
    req.date = "2031-01-01";

    assertThatThrownBy(() -> servicoFinanceiro.criar(req))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("muito distante");
    verify(transacaoRepository, never()).save(any());
  }
}
