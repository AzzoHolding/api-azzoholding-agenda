package br.com.phdigitalcode.azzo.agenda.pro.service;

import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import br.com.phdigitalcode.azzo.agenda.pro.dto.request.ConciliacaoRequest;
import br.com.phdigitalcode.azzo.agenda.pro.dto.request.RecurringTransactionRequest;
import br.com.phdigitalcode.azzo.agenda.pro.dto.request.TransacaoRequest;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.CategoriaResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.ConciliacaoDoPeriodoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.FluxoCaixaDiarioResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.PagedResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.RecurringTransactionResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.ResumoFinanceiroResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.TransacaoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.entity.PeriodoDeConciliacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.ProductCategory;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Profissional;
import br.com.phdigitalcode.azzo.agenda.pro.entity.RecurringTransaction;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantOperationalSettings;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Transacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TransactionCategory;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.MetodoPagamento;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.ModoDeConciliacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusConciliacao;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.TipoTransacao;
import br.com.phdigitalcode.azzo.agenda.pro.exception.ApiClientErrorException;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditConstants;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditEventCommand;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditService;
import br.com.phdigitalcode.azzo.agenda.pro.repository.PeriodoDeConciliacaoRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ProductCategoryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ProfissionalRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.RecurringTransactionRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransacaoQueryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransacaoQueryRepository.TransacaoFilter;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantOperationalSettingsRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransacaoRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.UsuarioRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TransactionCategoryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.security.AuthenticatedUser;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;
import br.com.phdigitalcode.azzo.agenda.pro.util.DataUtil;
import br.com.phdigitalcode.azzo.agenda.pro.util.NumericUtil;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Espelha {@code modules/finance/application/ServicoFinanceiro.java}.
 *
 * <p>O {@code jakarta.ws.rs.NotFoundException} do original (que o JAX-RS traduz em HTTP 404) vira
 * {@link ApiClientErrorException} com status 404 — o {@code GlobalExceptionHandler} ja trata essa
 * excecao preservando o status, entao o contrato HTTP fica identico.
 *
 * <p>O {@code StreamingOutput} do JAX-RS vira {@link StreamingResponseBody} do Spring MVC. O
 * conteudo gerado (BOM UTF-8, separador {@code ;}, formato de numero BR) e byte a byte o mesmo.
 */
@Service
public class ServicoFinanceiro {

  private static final ZoneId ZONA_BR = ZoneId.of("America/Sao_Paulo");
  private static final int LIMITE_DE_DUPLICIDADES = 10;

  @PersistenceContext private EntityManager entityManager;

  private final TransacaoRepository transacaoRepository;
  private final TransacaoQueryRepository transacaoQueryRepository;
  private final TransactionCategoryRepository transactionCategoryRepository;
  private final ProductCategoryRepository productCategoryRepository;
  private final RecurringTransactionRepository recurringTransactionRepository;
  private final ProfissionalRepository profissionalRepository;
  private final ContextoTenant contextoTenant;
  private final AuthenticatedUser authenticatedUser;
  private final AuditService auditService;
  private final CommissionService commissionService;
  private final TravaFinanceira travaFinanceira;
  private final TenantOperationalSettingsRepository tenantOperationalSettingsRepository;
  private final PeriodoDeConciliacaoRepository periodoDeConciliacaoRepository;
  private final UsuarioRepository usuarioRepository;

  public ServicoFinanceiro(
      TransacaoRepository transacaoRepository,
      TransacaoQueryRepository transacaoQueryRepository,
      TransactionCategoryRepository transactionCategoryRepository,
      ProductCategoryRepository productCategoryRepository,
      RecurringTransactionRepository recurringTransactionRepository,
      ProfissionalRepository profissionalRepository,
      ContextoTenant contextoTenant,
      AuthenticatedUser authenticatedUser,
      AuditService auditService,
      CommissionService commissionService,
      TravaFinanceira travaFinanceira,
      TenantOperationalSettingsRepository tenantOperationalSettingsRepository,
      PeriodoDeConciliacaoRepository periodoDeConciliacaoRepository,
      UsuarioRepository usuarioRepository) {
    this.transacaoRepository = transacaoRepository;
    this.transacaoQueryRepository = transacaoQueryRepository;
    this.transactionCategoryRepository = transactionCategoryRepository;
    this.productCategoryRepository = productCategoryRepository;
    this.recurringTransactionRepository = recurringTransactionRepository;
    this.profissionalRepository = profissionalRepository;
    this.contextoTenant = contextoTenant;
    this.authenticatedUser = authenticatedUser;
    this.auditService = auditService;
    this.commissionService = commissionService;
    this.travaFinanceira = travaFinanceira;
    this.tenantOperationalSettingsRepository = tenantOperationalSettingsRepository;
    this.periodoDeConciliacaoRepository = periodoDeConciliacaoRepository;
    this.usuarioRepository = usuarioRepository;
  }

  // ─── LISTAGEM COM PAGINACAO E FILTROS (F0.3) ─────────────────────────────

  @Transactional(readOnly = true)
  public PagedResponse<TransacaoResponse> listar(
      Instant from,
      Instant to,
      TipoTransacao type,
      UUID categoryId,
      MetodoPagamento paymentMethod,
      UUID professionalId,
      Boolean reconciled,
      String q,
      StatusConciliacao reconciliationStatus,
      int page,
      int limit) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    TransacaoFilter filter =
        new TransacaoFilter(
            tenantId,
            from,
            to,
            type,
            categoryId,
            paymentMethod,
            professionalId,
            reconciled,
            q,
            reconciliationStatus);

    long totalCount = transacaoQueryRepository.countFiltered(filter);
    List<TransacaoResponse> items =
        transacaoQueryRepository.listFiltered(filter, page, limit).stream().map(this::toResponse).toList();

    PagedResponse<TransacaoResponse> response = new PagedResponse<>();
    response.items = items;
    response.totalCount = totalCount;
    response.currentPage = page;
    response.totalPages = limit > 0 ? (int) Math.ceil((double) totalCount / limit) : 0;
    return response;
  }

  // ─── RESUMO COM FILTRO DE PERIODO (F0.1) ─────────────────────────────────

  @Transactional(readOnly = true)
  public ResumoFinanceiroResponse resumo(
      Instant from,
      Instant to,
      TipoTransacao type,
      UUID categoryId,
      MetodoPagamento paymentMethod,
      UUID professionalId,
      Boolean reconciled,
      String q,
      StatusConciliacao reconciliationStatus) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    TransacaoFilter filtro =
        new TransacaoFilter(
            tenantId,
            from,
            to,
            type,
            categoryId,
            paymentMethod,
            professionalId,
            reconciled,
            q,
            reconciliationStatus);
    TransacaoQueryRepository.SummaryTotals summaryTotals =
        transacaoQueryRepository.summarizeFiltered(filtro);
    TransacaoQueryRepository.ReconciliationCounts contagens =
        transacaoQueryRepository.countByReconciliationStatus(filtro);

    ResumoFinanceiroResponse r = new ResumoFinanceiroResponse();
    r.totalIncome = summaryTotals.totalIncome();
    r.totalExpenses = summaryTotals.totalExpenses();
    r.balance = NumericUtil.subtract(r.totalIncome, r.totalExpenses);
    r.pendingCount = contagens.pending();
    r.reconciledCount = contagens.reconciled();
    r.divergentCount = contagens.divergent();
    r.reconciliationMode = modoDeConciliacao(tenantId).name();
    return r;
  }

  // ─── CATEGORIAS (F0.4 / F1.5) ────────────────────────────────────────────

  @Transactional(readOnly = true)
  public List<CategoriaResponse> listarCategorias() {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    Map<UUID, Long> transactionCountByCategoryId = mapTransactionCountByCategoryId(tenantId);
    return transactionCategoryRepository.findByTenantIdOrderByName(tenantId).stream()
        .map(
            c -> {
              CategoriaResponse r = new CategoriaResponse();
              r.id = c.getId().toString();
              r.name = c.getName();
              r.transactionCount = transactionCountByCategoryId.getOrDefault(c.getId(), 0L);
              return r;
            })
        .toList();
  }

  @Transactional
  public CategoriaResponse criarCategoria(String nome) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    TransactionCategory cat = resolveTransactionCategory(tenantId, nome != null ? nome.trim() : null);
    CategoriaResponse r = new CategoriaResponse();
    r.id = cat.getId().toString();
    r.name = cat.getName();
    registrarAuditoriaFinanceiro(
        tenantId, "FINANCE_CATEGORY_CREATE", "CATEGORY", null, Map.of("name", cat.getName()), r.id);
    return r;
  }

  @Transactional
  public CategoriaResponse renomearCategoria(UUID id, String novoNome) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();

    TransactionCategory cat =
        transactionCategoryRepository
            .findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new ApiClientErrorException("Categoria não encontrada", 404));

    String normalized = normalizeNullable(novoNome);
    if (normalized == null) throw new IllegalArgumentException("Nome da categoria é obrigatório");

    // Unicidade dentro do tenant (ignorando case)
    TransactionCategory existente =
        transactionCategoryRepository.findByTenantAndName(tenantId, normalized).orElse(null);
    if (existente != null && !existente.getId().equals(id)) {
      throw new IllegalArgumentException("Já existe uma categoria com este nome");
    }

    String nomeAnterior = cat.getName();
    cat.setName(normalized);
    registrarAuditoriaFinanceiro(
        tenantId,
        "FINANCE_CATEGORY_RENAME",
        "CATEGORY",
        Map.of("name", nomeAnterior),
        Map.of("name", normalized),
        id.toString());
    CategoriaResponse r = new CategoriaResponse();
    r.id = cat.getId().toString();
    r.name = cat.getName();
    r.transactionCount = countTransactionsByCategory(tenantId, cat.getId());
    return r;
  }

  @Transactional
  public void excluirCategoria(UUID id) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();

    TransactionCategory cat =
        transactionCategoryRepository
            .findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new ApiClientErrorException("Categoria não encontrada", 404));

    long vinculadas = countTransactionsByCategory(tenantId, id);
    if (vinculadas > 0) {
      throw new IllegalStateException(
          "Não é possível excluir: existem " + vinculadas + " lancamento(s) vinculado(s) a esta categoria");
    }

    registrarAuditoriaFinanceiro(
        tenantId,
        "FINANCE_CATEGORY_DELETE",
        "CATEGORY",
        Map.of("name", cat.getName()),
        null,
        id.toString());
    transactionCategoryRepository.delete(cat);
  }

  // ─── CRIAR / ATUALIZAR / DELETAR ─────────────────────────────────────────

  @Transactional
  public TransacaoResponse criar(TransacaoRequest req) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();

    exigirVinculosDoSalao(tenantId, req);
    Transacao t = new Transacao();
    t.setTenantId(tenantId);
    t.setAppointmentId(parseUuidNullable(req.appointmentId));
    t.setProfessionalId(parseUuidNullable(req.professionalId));
    t.setStockItemId(parseUuidNullable(req.productId));
    ProductCategory resolvedProductCategoryEntity = resolveProductCategory(tenantId, req.productCategory);
    t.setProductCategoryId(
        resolvedProductCategoryEntity != null ? resolvedProductCategoryEntity.getId() : null);
    t.setProductCategoryRef(resolvedProductCategoryEntity);
    t.setType(resolveTipoTransacao(req.type));
    TransactionCategory resolvedCategoryEntity = resolveTransactionCategory(tenantId, req.category);
    t.setCategoryId(resolvedCategoryEntity.getId());
    t.setCategoryRef(resolvedCategoryEntity);
    t.setDescription(normalizeNullable(req.description));
    t.setAmount(resolveAmount(req));
    t.setPaymentMethod(resolveMetodoPagamento(req.paymentMethod));
    t.setDate(DataUtil.parseInstantISO(req.date));

    // Data fora de hoje so o dono, nunca mais de um ano a frente, e nunca num dia com caixa
    // fechado — ver TravaFinanceira.
    travaFinanceira.exigirDataDeLancamentoManual(
        tenantId, t.getDate(), "FINANCE_TRANSACTION_CREATE", null, buildAuditPayload(req));
    travaFinanceira.exigirDiaAberto(
        tenantId, t.getDate(), "FINANCE_TRANSACTION_CREATE", "TRANSACTION", null, buildAuditPayload(req));

    transacaoRepository.save(t);
    String resolvedProductCategory =
        t.getProductCategoryRef() != null
            ? t.getProductCategoryRef().getName()
            : normalizeNullable(req.productCategory);
    if (t.getType() == TipoTransacao.INCOME
        && t.getProfessionalId() != null
        && (t.getStockItemId() != null || resolvedProductCategory != null)) {
      commissionService.registerProductCommissionIfApplicable(
          tenantId,
          t.getId(),
          t.getProfessionalId(),
          t.getStockItemId(),
          resolvedProductCategory,
          NumericUtil.toCents(t.getAmount()),
          t.getDate(),
          t.getDescription());
    }
    // O evento guarda o que FOI gravado (categoria e forma resolvidas), e nao o pedido cru.
    registrarAuditoriaFinanceiro(
        tenantId,
        "FINANCE_TRANSACTION_CREATE",
        null,
        buildAuditPayloadFromTransacao(t),
        t.getId() != null ? t.getId().toString() : null);
    return toResponse(t);
  }

  @Transactional
  public TransacaoResponse atualizar(UUID id, TransacaoRequest req) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();

    Transacao t =
        transacaoRepository
            .findAtivaByIdAndTenant(id, tenantId)
            .orElseThrow(() -> new ApiClientErrorException("Transação não encontrada", 404));

    // Snapshot para auditoria e deteccao de mudancas que afetam a comissao.
    Map<String, Object> before = buildAuditPayloadFromTransacao(t);

    exigirLancamentoManual(tenantId, t, "FINANCE_TRANSACTION_UPDATE", buildAuditPayload(req));
    exigirNaoConciliado(tenantId, t, "FINANCE_TRANSACTION_UPDATE", buildAuditPayload(req));
    // O dia de ORIGEM e o de DESTINO: tirar dinheiro de um dia fechado e tao grave quanto por.
    travaFinanceira.exigirDiaAberto(
        tenantId, t.getDate(), "FINANCE_TRANSACTION_UPDATE", "TRANSACTION", id.toString(),
        buildAuditPayload(req));
    Instant novaData = DataUtil.parseInstantISO(req.date);
    travaFinanceira.exigirDataDeLancamentoManual(
        tenantId, novaData, "FINANCE_TRANSACTION_UPDATE", id.toString(), buildAuditPayload(req));
    travaFinanceira.exigirDiaAberto(
        tenantId, novaData, "FINANCE_TRANSACTION_UPDATE", "TRANSACTION", id.toString(),
        buildAuditPayload(req));

    exigirVinculosDoSalao(tenantId, req);
    UUID newProfessionalId = parseUuidNullable(req.professionalId);
    UUID newStockItemId = parseUuidNullable(req.productId);
    BigDecimal newAmount = resolveAmount(req);
    TipoTransacao newType = resolveTipoTransacao(req.type);

    boolean commissionAffected =
        t.getType() == TipoTransacao.INCOME
            && t.getProfessionalId() != null
            && (t.getStockItemId() != null || t.getProductCategoryId() != null)
            && (!Objects.equals(t.getAmount(), newAmount)
                || !Objects.equals(t.getProfessionalId(), newProfessionalId)
                || !Objects.equals(t.getStockItemId(), newStockItemId)
                || t.getType() != newType);

    if (commissionAffected) {
      commissionService.reverseProductCommissionIfApplicable(tenantId, id, "Transacao editada");
    }

    t.setType(newType);
    TransactionCategory resolvedCategory = resolveTransactionCategory(tenantId, req.category);
    t.setCategoryId(resolvedCategory.getId());
    t.setCategoryRef(resolvedCategory);
    t.setDescription(normalizeNullable(req.description));
    t.setAmount(newAmount);
    t.setPaymentMethod(resolveMetodoPagamento(req.paymentMethod));
    t.setDate(DataUtil.parseInstantISO(req.date));
    t.setProfessionalId(newProfessionalId);
    t.setStockItemId(newStockItemId);
    ProductCategory resolvedProductCategory = resolveProductCategory(tenantId, req.productCategory);
    t.setProductCategoryId(resolvedProductCategory != null ? resolvedProductCategory.getId() : null);
    t.setProductCategoryRef(resolvedProductCategory);

    String resolvedProductCategoryName =
        t.getProductCategoryRef() != null
            ? t.getProductCategoryRef().getName()
            : normalizeNullable(req.productCategory);
    if (t.getType() == TipoTransacao.INCOME
        && t.getProfessionalId() != null
        && (t.getStockItemId() != null || resolvedProductCategoryName != null)) {
      commissionService.registerProductCommissionIfApplicable(
          tenantId,
          t.getId(),
          t.getProfessionalId(),
          t.getStockItemId(),
          resolvedProductCategoryName,
          NumericUtil.toCents(t.getAmount()),
          t.getDate(),
          t.getDescription());
    }

    registrarAuditoriaFinanceiro(
        tenantId, "FINANCE_TRANSACTION_UPDATE", before, buildAuditPayloadFromTransacao(t), id.toString());
    return toResponse(t);
  }

  @Transactional
  public void deletar(UUID id) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    Transacao t =
        transacaoRepository
            .findAtivaByIdAndTenant(id, tenantId)
            .orElseThrow(() -> new ApiClientErrorException("Transação não encontrada", 404));

    Map<String, Object> before = buildAuditPayloadFromTransacao(t);

    exigirLancamentoManual(tenantId, t, "FINANCE_TRANSACTION_DELETE", null);
    exigirNaoConciliado(tenantId, t, "FINANCE_TRANSACTION_DELETE", null);
    travaFinanceira.exigirDiaAberto(
        tenantId, t.getDate(), "FINANCE_TRANSACTION_DELETE", "TRANSACTION", id.toString(), null);

    // Soft delete (F2.3)
    t.setDeletedAt(Instant.now());
    t.setDeletedBy(authenticatedUser.idOuNulo());

    if (t.getType() == TipoTransacao.INCOME
        && t.getProfessionalId() != null
        && (t.getStockItemId() != null || t.getProductCategoryId() != null)) {
      commissionService.reverseProductCommissionIfApplicable(tenantId, id, "Transacao excluida");
    }
    registrarAuditoriaFinanceiro(tenantId, "FINANCE_TRANSACTION_DELETE", before, null, id.toString());
  }

  // ─── CONCILIACAO (F2.1) ──────────────────────────────────────────────────

  /**
   * Leva o lancamento a situacao pedida. Repetir o mesmo pedido nao muda nada nem gera outro evento:
   * e o que protege do duplo clique e da nova tentativa depois de falha de rede.
   *
   * <p>Reabrir e marcar divergencia exigem texto: quem fecha o mes precisa saber por que. Nada aqui
   * mexe em valor, data, tipo ou forma, e o valor do extrato e so anotacao: o saldo nao muda.
   */
  @Transactional
  public TransacaoResponse definirConciliacao(UUID id, ConciliacaoRequest pedido) {
    StatusConciliacao destino = resolverStatusPedido(pedido);
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    Transacao t =
        transacaoRepository
            .findAtivaByIdAndTenant(id, tenantId)
            .orElseThrow(() -> new ApiClientErrorException("Transação não encontrada", 404));

    StatusConciliacao origem = t.getReconciliationStatus();
    if (origem == destino) {
      return toResponse(t);
    }
    String justificativa = normalizeNullable(pedido.reason);
    if (destino == StatusConciliacao.PENDING && justificativa == null) {
      throw new ApiClientErrorException("Informe por que a conciliação está sendo reaberta.", 400);
    }
    if (destino == StatusConciliacao.DIVERGENT && justificativa == null) {
      throw new ApiClientErrorException("Descreva a divergência encontrada no extrato.", 400);
    }
    // Resolver uma divergencia continua sendo um a um: ela nao entra na conciliacao do periodo.
    if (origem == StatusConciliacao.PENDING
        && destino == StatusConciliacao.RECONCILED
        && modoDeConciliacao(tenantId) != ModoDeConciliacao.INDIVIDUAL) {
      throw new ApiClientErrorException("Este salão concilia por período, e não por lançamento.", 400);
    }
    aplicarConciliacao(tenantId, t, destino, justificativa, pedido.statementAmount, null);
    return toResponse(t);
  }

  /**
   * Finaliza a conciliacao do dia ou do mes, conforme o modo do salao, e guarda o intervalo.
   *
   * <p>No mes, ela vai ate agora (ou ate o fim do mes, se ja passou) e comeca onde a anterior do mes
   * terminou. Lancamento atrasado, com data dentro de uma conciliacao anterior do mes, entra na
   * proxima: por isso os pendentes contam desde o inicio do mes. O dia em curso e recusado.
   * Divergentes ficam de fora, e cada lancamento ganha o proprio evento de auditoria.
   */
  @Transactional
  public ConciliacaoDoPeriodoResponse conciliarPeriodo(String periodo) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    ModoDeConciliacao modo = modoDeConciliacao(tenantId);
    JanelaDeConciliacao janela = janelaDeConciliacao(tenantId, modo, periodo);
    List<Transacao> pendentes = lancamentosDaJanela(tenantId, StatusConciliacao.PENDING, janela);
    if (pendentes.isEmpty()) {
      throw new ApiClientErrorException("Não há lançamento pendente neste período.", 400);
    }
    String justificativa = "Conciliação de " + rotuloDaJanela(janela);
    UUID idDaConciliacao = UUID.randomUUID();
    PeriodoDeConciliacao conciliacao = new PeriodoDeConciliacao();
    conciliacao.setId(idDaConciliacao);
    conciliacao.setTenantId(tenantId);
    conciliacao.setMode(modo);
    conciliacao.setStartsAt(janela.inicio());
    conciliacao.setEndsAt(janela.fim());
    conciliacao.setReconciledCount(pendentes.size());
    conciliacao.setDivergentCount(
        lancamentosDaJanela(tenantId, StatusConciliacao.DIVERGENT, janela).size());
    conciliacao.setCreatedBy(authenticatedUser.idOuNulo());
    conciliacao.setCreatedAt(Instant.now());
    // A linha do periodo precisa existir antes: os lancamentos a referenciam por chave estrangeira
    // e o Hibernate descarregaria os UPDATEs dos lancamentos antes do INSERT do periodo.
    periodoDeConciliacaoRepository.saveAndFlush(conciliacao);
    pendentes.forEach(
        t ->
            aplicarConciliacao(
                tenantId, t, StatusConciliacao.RECONCILED, justificativa, null, idDaConciliacao));

    ConciliacaoDoPeriodoResponse resposta = toResponse(conciliacao);
    resposta.period = periodo.trim();
    return resposta;
  }

  @Transactional(readOnly = true)
  public ConciliacaoDoPeriodoResponse previaDoPeriodo(String periodo) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    JanelaDeConciliacao janela = janelaDeConciliacao(tenantId, modoDeConciliacao(tenantId), periodo);
    ConciliacaoDoPeriodoResponse resposta = new ConciliacaoDoPeriodoResponse();
    resposta.period = periodo.trim();
    resposta.startsAt = janela.inicio();
    resposta.endsAt = janela.fim();
    resposta.pending = lancamentosDaJanela(tenantId, StatusConciliacao.PENDING, janela).size();
    resposta.divergent = lancamentosDaJanela(tenantId, StatusConciliacao.DIVERGENT, janela).size();
    return resposta;
  }

  @Transactional(readOnly = true)
  public PagedResponse<ConciliacaoDoPeriodoResponse> conciliacoesFinalizadas(int pagina, int limite) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    Page<PeriodoDeConciliacao> encontradas =
        periodoDeConciliacaoRepository.findByTenantIdOrderByEndsAtDesc(
            tenantId, PageRequest.of(pagina, limite));
    Map<UUID, String> nomes = new HashMap<>();
    usuarioRepository
        .findAllById(
            encontradas.getContent().stream()
                .map(PeriodoDeConciliacao::getCreatedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()))
        .forEach(usuario -> nomes.put(usuario.getId(), usuario.getName()));

    PagedResponse<ConciliacaoDoPeriodoResponse> resposta = new PagedResponse<>();
    resposta.items =
        encontradas.getContent().stream()
            .map(
                conciliacao -> {
                  ConciliacaoDoPeriodoResponse item = toResponse(conciliacao);
                  item.createdByName = nomes.get(conciliacao.getCreatedBy());
                  return item;
                })
            .toList();
    resposta.totalCount = encontradas.getTotalElements();
    resposta.currentPage = pagina;
    resposta.totalPages = encontradas.getTotalPages();
    return resposta;
  }

  @Transactional(readOnly = true)
  public List<TransacaoResponse> lancamentosDaConciliacao(UUID id) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    periodoDeConciliacaoRepository
        .findByIdAndTenantId(id, tenantId)
        .orElseThrow(() -> new ApiClientErrorException("Conciliação não encontrada", 404));
    return transacaoRepository.listarDaConciliacao(tenantId, id).stream()
        .map(this::toResponse)
        .toList();
  }

  private ConciliacaoDoPeriodoResponse toResponse(PeriodoDeConciliacao conciliacao) {
    ConciliacaoDoPeriodoResponse resposta = new ConciliacaoDoPeriodoResponse();
    resposta.id = conciliacao.getId() != null ? conciliacao.getId().toString() : null;
    resposta.mode = conciliacao.getMode() != null ? conciliacao.getMode().name() : null;
    resposta.createdAt = conciliacao.getCreatedAt();
    resposta.startsAt = conciliacao.getStartsAt();
    resposta.endsAt = conciliacao.getEndsAt();
    resposta.reconciled = conciliacao.getReconciledCount();
    resposta.divergent = conciliacao.getDivergentCount();
    return resposta;
  }

  /** {@code piso} e desde quando os pendentes contam; {@code inicio} e o que a tela mostra. */
  private record JanelaDeConciliacao(Instant piso, Instant inicio, Instant fim) {}

  private JanelaDeConciliacao janelaDeConciliacao(
      UUID tenantId, ModoDeConciliacao modo, String periodo) {
    if (modo == ModoDeConciliacao.INDIVIDUAL) {
      throw new ApiClientErrorException("Este salão concilia lançamento a lançamento.", 400);
    }
    if (modo == ModoDeConciliacao.DAILY) {
      LocalDate dia = parsePeriodo(periodo, LocalDate::parse, "Informe o dia da conciliação.");
      if (!dia.isBefore(LocalDate.now(ZONA_BR))) {
        throw new ApiClientErrorException("Só é possível conciliar um dia já encerrado.", 400);
      }
      Instant inicio = dia.atStartOfDay(ZONA_BR).toInstant();
      return new JanelaDeConciliacao(inicio, inicio, dia.plusDays(1).atStartOfDay(ZONA_BR).toInstant());
    }
    YearMonth mes = parsePeriodo(periodo, YearMonth::parse, "Informe o mês da conciliação.");
    Instant agora = Instant.now();
    Instant inicioDoMes = mes.atDay(1).atStartOfDay(ZONA_BR).toInstant();
    if (inicioDoMes.isAfter(agora)) {
      throw new ApiClientErrorException("Só é possível conciliar até hoje.", 400);
    }
    Instant fimDoMes = mes.plusMonths(1).atDay(1).atStartOfDay(ZONA_BR).toInstant();
    Instant fim = fimDoMes.isAfter(agora) ? agora : fimDoMes;
    Instant inicio =
        periodoDeConciliacaoRepository
            .findFirstByTenantIdAndEndsAtGreaterThanAndEndsAtLessThanEqualOrderByEndsAtDesc(
                tenantId, inicioDoMes, fim)
            .map(PeriodoDeConciliacao::getEndsAt)
            .orElse(inicioDoMes);
    return new JanelaDeConciliacao(inicioDoMes, inicio, fim);
  }

  private <T> T parsePeriodo(String periodo, Function<String, T> leitor, String mensagem) {
    try {
      return leitor.apply(periodo.trim());
    } catch (DateTimeParseException e) {
      throw new ApiClientErrorException(mensagem, 400);
    }
  }

  private List<Transacao> lancamentosDaJanela(
      UUID tenantId, StatusConciliacao status, JanelaDeConciliacao janela) {
    return transacaoRepository.listarDoPeriodoPorConciliacao(
        tenantId, status, janela.piso(), janela.fim());
  }

  private String rotuloDaJanela(JanelaDeConciliacao janela) {
    DateTimeFormatter formato = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    LocalDate inicio = janela.inicio().atZone(ZONA_BR).toLocalDate();
    LocalDate fim = janela.fim().minusNanos(1).atZone(ZONA_BR).toLocalDate();
    return inicio.equals(fim)
        ? inicio.format(formato)
        : inicio.format(formato) + " a " + fim.format(formato);
  }

  /** Sem linha de configuracao, vale o padrao: lancamento a lancamento. */
  private ModoDeConciliacao modoDeConciliacao(UUID tenantId) {
    return tenantOperationalSettingsRepository
        .findById(tenantId)
        .map(TenantOperationalSettings::getReconciliationMode)
        .orElse(ModoDeConciliacao.INDIVIDUAL);
  }

  private void aplicarConciliacao(
      UUID tenantId,
      Transacao t,
      StatusConciliacao destino,
      String justificativa,
      BigDecimal valorNoExtrato,
      UUID idDaConciliacao) {
    StatusConciliacao origem = t.getReconciliationStatus();
    boolean conciliado = destino == StatusConciliacao.RECONCILED;
    boolean pendente = destino == StatusConciliacao.PENDING;
    // Reabrir ou divergir tira o lancamento do grupo; conciliar um a um nao o poe em nenhum.
    t.setReconciliationPeriodId(conciliado ? idDaConciliacao : null);
    t.setReconciliationStatus(destino);
    t.setReconciled(conciliado);
    t.setReconciledAt(conciliado ? Instant.now() : null);
    t.setReconciledBy(pendente ? null : authenticatedUser.idOuNulo());
    t.setReconciliationNote(pendente ? null : justificativa);
    t.setStatementAmount(destino == StatusConciliacao.DIVERGENT ? valorNoExtrato : null);

    Map<String, Object> depois = new LinkedHashMap<>();
    depois.put("reconciliationStatus", destino.name());
    if (justificativa != null) depois.put("reason", justificativa);
    if (t.getStatementAmount() != null) depois.put("statementAmount", t.getStatementAmount());
    registrarAuditoriaFinanceiro(
        tenantId,
        "FINANCE_TRANSACTION_RECONCILE",
        Map.of("reconciliationStatus", origem.name()),
        depois,
        t.getId().toString());
  }

  private StatusConciliacao resolverStatusPedido(ConciliacaoRequest pedido) {
    if (pedido.status != null && !pedido.status.isBlank()) {
      try {
        return StatusConciliacao.valueOf(pedido.status.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException e) {
        throw new ApiClientErrorException("Situação de conciliação inválida.", 400);
      }
    }
    if (pedido.reconciled != null) {
      return pedido.reconciled ? StatusConciliacao.RECONCILED : StatusConciliacao.PENDING;
    }
    throw new ApiClientErrorException("Informe a situação da conciliação.", 400);
  }

  /**
   * Quem pode repetir este lancamento: mesmo tipo, valor e forma, do dia anterior ao seguinte. So
   * aviso. Para um lancamento automatico, so os manuais contam: duas vendas iguais no dia sao rotina.
   */
  @Transactional(readOnly = true)
  public List<TransacaoResponse> possiveisDuplicidades(UUID id) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    Transacao t =
        transacaoRepository
            .findAtivaByIdAndTenant(id, tenantId)
            .orElseThrow(() -> new ApiClientErrorException("Transação não encontrada", 404));

    LocalDate dia = t.getDate().atZone(ZONA_BR).toLocalDate();
    Instant de = dia.minusDays(1).atStartOfDay(ZONA_BR).toInstant();
    Instant ate = dia.plusDays(2).atStartOfDay(ZONA_BR).minusNanos(1).toInstant();
    boolean automatico =
        t.getComandaId() != null || t.getAppointmentId() != null || t.getRecurringId() != null;
    return transacaoQueryRepository
        .listPossibleDuplicates(t, de, ate, automatico, LIMITE_DE_DUPLICIDADES)
        .stream()
        .map(this::toResponse)
        .toList();
  }

  // ─── EXPORTACAO CSV (F1.2)───────────────────────────────────────────────

  @Transactional(readOnly = true)
  public StreamingResponseBody exportarCsv(
      Instant from,
      Instant to,
      TipoTransacao type,
      UUID categoryId,
      MetodoPagamento paymentMethod,
      UUID professionalId,
      Boolean reconciled,
      String q,
      StatusConciliacao reconciliationStatus) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    List<Transacao> transacoes =
        transacaoQueryRepository.listFiltered(
            new TransacaoFilter(
                tenantId,
                from,
                to,
                type,
                categoryId,
                paymentMethod,
                professionalId,
                reconciled,
                q,
                reconciliationStatus),
            0,
            0);

    // Materializa as linhas ainda dentro da transacao/sessao — o StreamingResponseBody so e
    // executado depois que o controller retorna, quando a sessao JPA ja esta fechada.
    List<String> linhas = new ArrayList<>(transacoes.size());
    DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZONA_BR);
    for (Transacao t : transacoes) {
      String data = t.getDate() != null ? fmt.format(t.getDate()) : "";
      String tipo = t.getType() != null ? (t.getType() == TipoTransacao.INCOME ? "Entrada" : "Saida") : "";
      String categoria = t.getCategoryRef() != null ? escapeCsv(t.getCategoryRef().getName()) : "";
      String descricao = escapeCsv(t.getDescription());
      // Formato BR: virgula decimal, ponto milhar -> "1.234,56"
      String valor =
          String.format("%,.2f", t.getAmount().doubleValue())
              .replace('.', '#')
              .replace(',', '.')
              .replace('#', ',');
      String pagamento = t.getPaymentMethod() != null ? translatePaymentMethod(t.getPaymentMethod()) : "";
      String profissional = resolveProfessionalCsvCell(tenantId, t.getProfessionalId());
      String conciliado =
          t.getReconciliationStatus() == StatusConciliacao.DIVERGENT
              ? "Divergente"
              : t.isReconciled() ? "Sim" : "Nao";
      linhas.add(
          String.join(
              ";", data, tipo, categoria, descricao, valor, pagamento, profissional, conciliado));
    }

    return output -> {
      // BOM UTF-8 para compatibilidade com Excel BR
      output.write(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
      try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8))) {
        writer.println("Data;Tipo;Categoria;Descricao;Valor (R$);Forma de Pagamento;Profissional;Conciliado");
        for (String linha : linhas) {
          writer.println(linha);
        }
        writer.flush();
      }
    };
  }

  /**
   * O original le {@code t.professional.name} (associacao {@code @ManyToOne}) e cai no id quando a
   * associacao e nula. Aqui a entidade guarda so o id, entao o nome vem do repositorio — mesmo
   * resultado, com o mesmo fallback para o id.
   */
  private String resolveProfessionalCsvCell(UUID tenantId, UUID professionalId) {
    if (professionalId == null) return "";
    return profissionalRepository
        .findByIdAndTenantId(professionalId, tenantId)
        .map(Profissional::getName)
        .map(this::escapeCsv)
        .orElse(professionalId.toString());
  }

  private String escapeCsv(String value) {
    if (value == null) return "";
    String v = br.com.phdigitalcode.azzo.agenda.pro.util.CelulaCsv.semFormula(value).replace("\"", "\"\"");
    if (v.contains(";") || v.contains("\"") || v.contains("\n")) {
      return "\"" + v + "\"";
    }
    return v;
  }

  private String translatePaymentMethod(MetodoPagamento method) {
    return switch (method) {
      case PIX -> "Pix";
      case CREDIT_CARD -> "Cartao de Credito";
      case DEBIT_CARD -> "Cartao de Debito";
      case CASH -> "Dinheiro";
      case OTHER -> "Outro";
    };
  }

  // ─── FLUXO DE CAIXA (F1.4) ───────────────────────────────────────────────

  @Transactional(readOnly = true)
  public List<FluxoCaixaDiarioResponse> fluxoDeCaixa(LocalDate from, LocalDate to) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();

    @SuppressWarnings("unchecked")
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT
                  gs.d::date AS metric_date,
                  COALESCE(c.total_income,   0) AS total_income,
                  COALESCE(c.total_expenses, 0) AS total_expenses,
                  COALESCE(c.balance,        0) AS balance
                FROM generate_series(CAST(:from AS date), CAST(:to AS date), '1 day'::interval) AS gs(d)
                LEFT JOIN mv_finance_cashflow_daily c
                  ON c.metric_date = gs.d AND c.tenant_id = :tenantId
                ORDER BY gs.d
                """)
            .setParameter("from", from)
            .setParameter("to", to)
            .setParameter("tenantId", tenantId)
            .getResultList();

    List<FluxoCaixaDiarioResponse> result = new ArrayList<>();
    for (Object[] row : rows) {
      FluxoCaixaDiarioResponse item = new FluxoCaixaDiarioResponse();
      item.date = row[0].toString();
      item.income = NumericUtil.normalize((BigDecimal) row[1]);
      item.expenses = NumericUtil.normalize((BigDecimal) row[2]);
      item.balance = NumericUtil.normalize((BigDecimal) row[3]);
      result.add(item);
    }
    return result;
  }

  // ─── RECORRENTES (F2.2) ──────────────────────────────────────────────────

  @Transactional(readOnly = true)
  public List<RecurringTransactionResponse> listarRecorrentes() {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    return recurringTransactionRepository
        .findByTenantIdAndActiveTrueOrderByCreatedAtDesc(tenantId)
        .stream()
        .map(this::toRecurringResponse)
        .toList();
  }

  @Transactional
  public RecurringTransactionResponse criarRecorrente(RecurringTransactionRequest req) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();

    if ("MONTHLY".equals(req.frequency)
        && (req.dayOfMonth == null || req.dayOfMonth < 1 || req.dayOfMonth > 28)) {
      throw new IllegalArgumentException("Para recorrencia MONTHLY, informe dayOfMonth entre 1 e 28");
    }
    if ("WEEKLY".equals(req.frequency)
        && (req.dayOfWeek == null || req.dayOfWeek < 0 || req.dayOfWeek > 6)) {
      throw new IllegalArgumentException("Para recorrencia WEEKLY, informe dayOfWeek entre 0 e 6");
    }

    RecurringTransaction rt = new RecurringTransaction();
    rt.setTenantId(tenantId);
    rt.setType(resolveTipoTransacao(req.type));
    rt.setCategoryId(parseUuidNullable(req.categoryId));
    rt.setDescription(req.description.trim());
    rt.setAmount(req.amount);
    rt.setPaymentMethod(resolveMetodoPagamento(req.paymentMethod));
    rt.setFrequency(req.frequency);
    rt.setDayOfMonth(req.dayOfMonth != null ? req.dayOfMonth.shortValue() : null);
    rt.setDayOfWeek(req.dayOfWeek != null ? req.dayOfWeek.shortValue() : null);
    recurringTransactionRepository.save(rt);
    RecurringTransactionResponse criada = toRecurringResponse(rt);
    registrarAuditoriaFinanceiro(
        tenantId,
        "FINANCE_RECURRING_CREATE",
        "RECURRING_TRANSACTION",
        null,
        criada,
        rt.getId() != null ? rt.getId().toString() : null);
    return criada;
  }

  @Transactional
  public void desativarRecorrente(UUID id) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    RecurringTransaction rt =
        recurringTransactionRepository
            .findByIdAndTenantId(id, tenantId)
            .filter(RecurringTransaction::isActive)
            .orElseThrow(() -> new ApiClientErrorException("Recorrencia não encontrada", 404));
    RecurringTransactionResponse antes = toRecurringResponse(rt);
    rt.setActive(false);
    registrarAuditoriaFinanceiro(
        tenantId,
        "FINANCE_RECURRING_DEACTIVATE",
        "RECURRING_TRANSACTION",
        antes,
        toRecurringResponse(rt),
        id.toString());
  }

  /**
   * Chamado pelo scheduler diariamente. Para cada template ativo, verifica se hoje e o dia de
   * geracao; se sim, cria a transacao se ainda nao existe.
   */
  @Transactional
  public void gerarLancamentosRecorrentes() {
    LocalDate hoje = LocalDate.now(ZONA_BR);
    int diaMes = hoje.getDayOfMonth();
    int diaSemana = hoje.getDayOfWeek().getValue() % 7; // 0=dom ... 6=sab (ISO: 1=seg -> ajuste)

    Instant inicioDia = hoje.atStartOfDay(ZONA_BR).toInstant();
    Instant fimDia = hoje.plusDays(1).atStartOfDay(ZONA_BR).toInstant();

    for (RecurringTransaction rt : recurringTransactionRepository.findByActiveTrue()) {
      boolean deveGerar = false;
      if ("MONTHLY".equals(rt.getFrequency())
          && rt.getDayOfMonth() != null
          && rt.getDayOfMonth() == diaMes) {
        deveGerar = true;
      } else if ("WEEKLY".equals(rt.getFrequency())
          && rt.getDayOfWeek() != null
          && rt.getDayOfWeek() == diaSemana) {
        deveGerar = true;
      }
      if (!deveGerar) continue;

      // Idempotencia: nao gera dois lancamentos do mesmo template no mesmo dia.
      if (transacaoRepository.existsByRecurringInPeriod(rt.getTenantId(), rt.getId(), inicioDia, fimDia)) {
        continue;
      }

      Transacao t = new Transacao();
      t.setTenantId(rt.getTenantId());
      t.setType(rt.getType());
      t.setCategoryId(
          rt.getCategoryId() != null
              ? rt.getCategoryId()
              : resolveTransactionCategory(rt.getTenantId(), "Outros").getId());
      t.setDescription(rt.getDescription());
      t.setAmount(rt.getAmount());
      t.setPaymentMethod(rt.getPaymentMethod());
      t.setDate(inicioDia);
      t.setSource("RECURRING");
      t.setRecurringId(rt.getId());
      transacaoRepository.save(t);
    }
  }

  private RecurringTransactionResponse toRecurringResponse(RecurringTransaction rt) {
    RecurringTransactionResponse r = new RecurringTransactionResponse();
    r.id = rt.getId().toString();
    r.type = rt.getType() != null ? rt.getType().name() : null;
    r.categoryId = rt.getCategoryId() != null ? rt.getCategoryId().toString() : null;
    r.description = rt.getDescription();
    r.amount = rt.getAmount();
    r.paymentMethod = rt.getPaymentMethod() != null ? rt.getPaymentMethod().name() : null;
    r.frequency = rt.getFrequency();
    r.dayOfMonth = rt.getDayOfMonth() != null ? rt.getDayOfMonth().intValue() : null;
    r.dayOfWeek = rt.getDayOfWeek() != null ? rt.getDayOfWeek().intValue() : null;
    r.active = rt.isActive();
    r.createdAt = rt.getCreatedAt() != null ? rt.getCreatedAt().toString() : null;
    if (rt.getCategoryId() != null) {
      r.categoryName =
          transactionCategoryRepository
              .findById(rt.getCategoryId())
              .map(TransactionCategory::getName)
              .orElse(null);
    }
    return r;
  }

  // ─── UTILITARIOS PRIVADOS ────────────────────────────────────────────────

  /**
   * So o lancamento feito A MAO se edita ou exclui.
   *
   * <p>O que nasceu de uma venda (comanda) ou de um atendimento e a receita que o caixa confere:
   * mudar a data dele para 2031, ou exclui-lo, tirava o valor do dia e fazia o caixa bater com o
   * dinheiro fora da gaveta. A correcao desses passa pelo ESTORNO da comanda, que e so do dono e
   * desfaz tudo junto (receita, estoque, comissao, fidelidade).
   */
  private void exigirLancamentoManual(
      UUID tenantId, Transacao t, String acao, Object tentativa) {
    if (t.getComandaId() == null && t.getAppointmentId() == null) return;
    String motivo =
        t.getComandaId() != null
            ? "Este lancamento veio de uma comanda e nao pode ser alterado nem excluido. Para"
                + " desfazer a venda, o dono estorna a comanda."
            : "Este lancamento veio de um atendimento e nao pode ser alterado nem excluido.";
    travaFinanceira.registrarTentativaBloqueada(
        tenantId, acao, "TRANSACTION", t.getId() != null ? t.getId().toString() : null,
        tentativa, motivo);
    throw new IllegalArgumentException(motivo);
  }

  /**
   * Conciliado quer dizer "conferido contra o extrato". Editar ou excluir depois deixava a marca
   * dizendo que um valor que ja nao existe foi conferido (28/10/2026). Quem precisa corrigir reabre
   * a conciliacao, com justificativa, e edita.
   */
  private void exigirNaoConciliado(UUID tenantId, Transacao t, String acao, Object tentativa) {
    if (!t.isReconciled()) return;
    String motivo =
        "Este lançamento já foi conciliado. Reabra a conciliação antes de alterar ou excluir.";
    travaFinanceira.registrarTentativaBloqueada(
        tenantId, acao, "TRANSACTION", t.getId() != null ? t.getId().toString() : null,
        tentativa, motivo);
    throw new ApiClientErrorException(motivo, 409);
  }

  private void registrarAuditoriaFinanceiro(
      UUID tenantId, String action, Object before, Object after, String entityId) {
    registrarAuditoriaFinanceiro(tenantId, action, "TRANSACTION", before, after, entityId);
  }

  private void registrarAuditoriaFinanceiro(
      UUID tenantId,
      String action,
      String entityType,
      Object before,
      Object after,
      String entityId) {
    try {
      AuditEventCommand command = new AuditEventCommand();
      command.tenantId = tenantId;
      command.module = AuditConstants.Module.FINANCE;
      command.action = action;
      command.entityType = entityType;
      command.entityId = entityId;
      command.sourceChannel = AuditConstants.SourceChannel.API;
      command.before = before;
      command.after = after;
      auditService.recordSuccess(command);
    } catch (Exception ignored) {
      // Auditoria nao deve quebrar o fluxo principal.
    }
  }

  TransacaoResponse toResponse(Transacao t) {
    TransacaoResponse r = new TransacaoResponse();
    r.id = t.getId().toString();
    r.tenantId = t.getTenantId().toString();
    r.appointmentId = t.getAppointmentId() != null ? t.getAppointmentId().toString() : null;
    r.comandaId = t.getComandaId() != null ? t.getComandaId().toString() : null;
    r.professionalId = t.getProfessionalId() != null ? t.getProfessionalId().toString() : null;
    r.productId = t.getStockItemId() != null ? t.getStockItemId().toString() : null;
    r.productCategory = t.getProductCategoryRef() != null ? t.getProductCategoryRef().getName() : null;
    r.type = t.getType() != null ? t.getType().name() : null;
    r.category = t.getCategoryRef() != null ? t.getCategoryRef().getName() : null;
    r.description = t.getDescription();
    r.amount = t.getAmount();
    r.paymentMethod = t.getPaymentMethod() != null ? t.getPaymentMethod().name() : null;
    r.date = t.getDate() != null ? t.getDate().toString() : null;
    r.createdAt = t.getCreatedAt() != null ? t.getCreatedAt().toString() : null;
    r.reconciled = t.isReconciled();
    r.reconciledAt = t.getReconciledAt() != null ? t.getReconciledAt().toString() : null;
    r.reconciliationStatus = t.getReconciliationStatus().name();
    r.reconciledBy = t.getReconciledBy() != null ? t.getReconciledBy().toString() : null;
    r.reconciliationNote = t.getReconciliationNote();
    r.reconciliationPeriodId =
        t.getReconciliationPeriodId() != null ? t.getReconciliationPeriodId().toString() : null;
    r.statementAmount = t.getStatementAmount();
    r.source = t.getSource();
    r.recurringId = t.getRecurringId() != null ? t.getRecurringId().toString() : null;
    return r;
  }

  private UUID parseUuidNullable(String value) {
    if (value == null || value.isBlank()) return null;
    return UUID.fromString(value.trim());
  }

  private BigDecimal resolveAmount(TransacaoRequest req) {
    BigDecimal value = NumericUtil.normalize(req.amount);
    if (NumericUtil.isZeroOrNegative(value)) {
      throw new IllegalArgumentException("amount deve ser maior que zero");
    }
    return value;
  }

  private TipoTransacao resolveTipoTransacao(String value) {
    String normalized = normalizeNullable(value);
    if (normalized == null) throw new IllegalArgumentException("type é obrigatório");
    try {
      return TipoTransacao.valueOf(normalized.toUpperCase());
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException("type inválido");
    }
  }

  private MetodoPagamento resolveMetodoPagamento(String value) {
    String normalized = normalizeNullable(value);
    if (normalized == null) throw new IllegalArgumentException("paymentMethod é obrigatório");
    try {
      return MetodoPagamento.valueOf(normalized.toUpperCase());
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException("paymentMethod inválido");
    }
  }

  private String normalizeNullable(String value) {
    if (value == null || value.isBlank()) return null;
    return value.trim();
  }

  private TransactionCategory resolveTransactionCategory(UUID tenantId, String categoryName) {
    String normalized = normalizeNullable(categoryName);
    if (normalized == null) throw new IllegalArgumentException("Categoria da transação obrigatória");
    return transactionCategoryRepository
        .findByTenantAndName(tenantId, normalized)
        .orElseGet(
            () -> {
              TransactionCategory category = new TransactionCategory();
              category.setTenantId(tenantId);
              category.setName(normalized);
              return transactionCategoryRepository.save(category);
            });
  }

  private ProductCategory resolveProductCategory(UUID tenantId, String categoryName) {
    String normalized = normalizeNullable(categoryName);
    if (normalized == null) return null;
    return productCategoryRepository
        .findByTenantAndName(tenantId, normalized)
        .orElseGet(
            () -> {
              ProductCategory category = new ProductCategory();
              category.setTenantId(tenantId);
              category.setName(normalized);
              return productCategoryRepository.save(category);
            });
  }

  /**
   * O original conta com {@code transacaoRepository.count("tenantId = ?1 and categoryId = ?2")} —
   * <b>sem</b> filtro de soft delete, ao contrario do {@code mapTransactionCountByCategoryId}.
   * Comportamento preservado como esta (a assimetria existe no original).
   */
  /**
   * Pentest 14/10/2026 (FIN-009): o lancamento manual aceitava profissional, produto e agendamento de
   * QUALQUER salao — a comissao de produto era gerada para um profissional de outro tenant e o
   * lancamento ficava amarrado a dados alheios. Agora cada id informado tem de ser deste salao (404
   * igual a "nao existe", para nao confirmar id de outro salao). A comissao do lancamento manual com
   * produto continua: e o fluxo legitimo de venda avulsa de produto, e a receita entra junto.
   */
  private void exigirVinculosDoSalao(UUID tenantId, TransacaoRequest req) {
    UUID profissional = parseUuidNullable(req.professionalId);
    if (profissional != null
        && profissionalRepository.findByIdAndTenantId(profissional, tenantId).isEmpty()) {
      throw new ApiClientErrorException("Profissional não encontrado", 404);
    }
    exigirDoSalao("ItemEstoque", parseUuidNullable(req.productId), tenantId, "Produto nao encontrado");
    exigirDoSalao(
        "Agendamento", parseUuidNullable(req.appointmentId), tenantId, "Agendamento nao encontrado");
  }

  private void exigirDoSalao(String entidade, UUID id, UUID tenantId, String mensagem) {
    if (id == null) return;
    Object count =
        entityManager
            .createQuery("select count(e) from " + entidade + " e where e.id = :id and e.tenantId = :tenantId")
            .setParameter("id", id)
            .setParameter("tenantId", tenantId)
            .getSingleResult();
    if (!(count instanceof Number n) || n.longValue() == 0) {
      throw new ApiClientErrorException(mensagem, 404);
    }
  }

  private long countTransactionsByCategory(UUID tenantId, UUID categoryId) {
    Object count =
        entityManager
            .createQuery("select count(t) from Transacao t where t.tenantId = :tenantId and t.categoryId = :categoryId")
            .setParameter("tenantId", tenantId)
            .setParameter("categoryId", categoryId)
            .getSingleResult();
    return count instanceof Number number ? number.longValue() : 0L;
  }

  private Map<UUID, Long> mapTransactionCountByCategoryId(UUID tenantId) {
    @SuppressWarnings("unchecked")
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT
                  category_id,
                  COUNT(*)::bigint
                FROM transactions
                WHERE tenant_id = :tenantId
                  AND deleted_at IS NULL
                  AND category_id IS NOT NULL
                GROUP BY category_id
                """)
            .setParameter("tenantId", tenantId)
            .getResultList();

    Map<UUID, Long> counts = new HashMap<>();
    for (Object[] row : rows) {
      if (row == null || row.length < 2 || row[0] == null) continue;
      UUID categoryId = row[0] instanceof UUID uuid ? uuid : UUID.fromString(String.valueOf(row[0]));
      long count =
          row[1] instanceof Number number ? number.longValue() : Long.parseLong(String.valueOf(row[1]));
      counts.put(categoryId, count);
    }
    return counts;
  }

  private Map<String, Object> buildAuditPayloadFromTransacao(Transacao t) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("type", t.getType() != null ? t.getType().name() : null);
    payload.put("category", t.getCategoryRef() != null ? t.getCategoryRef().getName() : null);
    payload.put("description", t.getDescription());
    payload.put("amount", t.getAmount());
    payload.put("paymentMethod", t.getPaymentMethod() != null ? t.getPaymentMethod().name() : null);
    payload.put("date", t.getDate() != null ? t.getDate().toString() : null);
    payload.put(
        "origin",
        t.getComandaId() != null ? "COMANDA" : t.getAppointmentId() != null ? "APPOINTMENT" : "MANUAL");
    if (t.getComandaId() != null) payload.put("comandaId", t.getComandaId().toString());
    if (t.getAppointmentId() != null) payload.put("appointmentId", t.getAppointmentId().toString());
    payload.put("reconciled", t.isReconciled());
    if (t.getProfessionalId() != null) payload.put("professionalId", t.getProfessionalId().toString());
    if (t.getStockItemId() != null) payload.put("productId", t.getStockItemId().toString());
    if (t.getProductCategoryRef() != null) {
      payload.put("productCategory", t.getProductCategoryRef().getName());
    }
    return payload;
  }

  private Map<String, Object> buildAuditPayload(TransacaoRequest req) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("type", req.type);
    payload.put("category", req.category);
    payload.put("description", req.description);
    payload.put("amount", NumericUtil.normalize(req.amount));
    payload.put("paymentMethod", req.paymentMethod);
    payload.put("date", req.date);
    if (req.professionalId != null && !req.professionalId.isBlank()) {
      payload.put("professionalId", req.professionalId);
    }
    if (req.productId != null && !req.productId.isBlank()) payload.put("productId", req.productId);
    if (req.productCategory != null && !req.productCategory.isBlank()) {
      payload.put("productCategory", req.productCategory);
    }
    return payload;
  }
}
