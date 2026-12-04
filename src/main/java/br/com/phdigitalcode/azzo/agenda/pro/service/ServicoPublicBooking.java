package br.com.phdigitalcode.azzo.agenda.pro.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.phdigitalcode.azzo.agenda.pro.dto.PublicBookingDtos;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.ProfissionalResponse;
import br.com.phdigitalcode.azzo.agenda.pro.dto.response.ServicoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Agendamento;
import br.com.phdigitalcode.azzo.agenda.pro.entity.AgendamentoItem;
import br.com.phdigitalcode.azzo.agenda.pro.entity.AppointmentBookingFunnelEvent;
import br.com.phdigitalcode.azzo.agenda.pro.entity.AppointmentDeposit;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Cliente;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Profissional;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Servico;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Specialty;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Tenant;
import br.com.phdigitalcode.azzo.agenda.pro.dto.SalonDtos;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.BookingFunnelStage;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusAgendamento;
import br.com.phdigitalcode.azzo.agenda.pro.integration.TenantDepositPaymentService;
import br.com.phdigitalcode.azzo.agenda.pro.repository.AgendamentoItemRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.AgendamentoQueryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.AgendamentoRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.AppointmentBookingFunnelEventRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ClienteRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ProfissionalRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ProfissionalWorkingHourRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ServiceCategoryRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ServicoRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantRepository;
import br.com.phdigitalcode.azzo.agenda.pro.util.DataUtil;
import br.com.phdigitalcode.azzo.agenda.pro.util.JornadaDoProfissional;
import br.com.phdigitalcode.azzo.agenda.pro.util.NumericUtil;

/**
 * Espelha {@code modules/publicbooking/application/ServicoPublicBooking.java}. Rotas publicas
 * (sem autenticacao) consumidas pelo booking do frontend a partir do {@code slug} do salao.
 *
 * <p>Excecoes de validacao continuam {@link IllegalArgumentException} (nao
 * {@code ApiClientErrorException}), igual ao original — o {@code GlobalExceptionHandler} ja trata
 * {@code IllegalArgumentException} como erro funcional 400.
 */
@Service
public class ServicoPublicBooking {

  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ServicoPublicBooking.class);

  private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
  private static final ZoneId ZONE_BR = ZoneId.of("America/Sao_Paulo");

  private final TenantRepository tenantRepository;
  private final ServicoRepository servicoRepository;
  private final ServiceCategoryRepository serviceCategoryRepository;
  private final ProfissionalRepository profissionalRepository;
  private final AgendamentoRepository agendamentoRepository;
  private final AgendamentoItemRepository agendamentoItemRepository;
  private final ClienteRepository clienteRepository;
  private final AppointmentBookingFunnelEventRepository appointmentBookingFunnelEventRepository;
  private final TenantOperationalSettingsService tenantOperationalSettingsService;
  private final SpecialClosureService specialClosureService;
  private final NotificationService notificationService;
  private final TenantDepositPaymentService tenantDepositPaymentService;
  private final ProfissionalWorkingHourRepository profissionalWorkingHourRepository;
  private final AgendamentoQueryRepository agendamentoQueryRepository;

  private FotosDaEquipe fotos;

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setFotosDaEquipe(FotosDaEquipe fotos) {
    this.fotos = fotos;
  }

  /** Cupom de desconto no link publico (item 6). Por setter: o construtor nao muda. */
  private ServicoDeCupons servicoDeCupons;

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setServicoDeCupons(ServicoDeCupons servicoDeCupons) {
    this.servicoDeCupons = servicoDeCupons;
  }

  /**
   * A pagina publica confere o cupom antes de agendar: diz se vale e quanto desconta. Nao reserva nada (quem reserva
   * e o pedido do horario). Codigo que nao existe e codigo que nao vale para este pedido dao a mesma resposta.
   */
  // Sem @Transactional de proposito: a recusa do cupom (IllegalArgumentException) vem de uma transacao do
  // ServicoDeCupons e a marcaria para desfazer; aqui ela vira resposta, e a transacao de fora quebraria com 500.
  public br.com.phdigitalcode.azzo.agenda.pro.dto.CupomDtos.ValidarCupomPublicoResponse validarCupom(
      String slug, br.com.phdigitalcode.azzo.agenda.pro.dto.CupomDtos.ValidarCupomPublicoRequest request) {
    Tenant tenant = obterTenantPorSlug(slug);
    var r = new br.com.phdigitalcode.azzo.agenda.pro.dto.CupomDtos.ValidarCupomPublicoResponse();
    String ids = request.serviceIds == null || request.serviceIds.isEmpty() ? null : String.join(",", request.serviceIds);
    BigDecimal base = BigDecimal.ZERO;
    java.util.Map<UUID, BigDecimal> valorPorServico = new java.util.HashMap<>();
    for (Servico s : resolveSelectedServices(tenant.getId(), request.serviceId, ids)) {
      base = NumericUtil.add(base, s.getPrice());
      valorPorServico.merge(s.getId(), s.getPrice(), BigDecimal::add);
    }
    if (servicoDeCupons == null || base.signum() <= 0) {
      r.valido = false;
      r.mensagem = "Escolha o serviço antes de usar o cupom.";
      return r;
    }
    UUID clienteId = clientePeloTelefone(tenant.getId(), request.telefone);
    try {
      BigDecimal desconto = servicoDeCupons.simularPublico(tenant.getId(), request.codigo, clienteId, base, valorPorServico);
      r.valido = true;
      r.desconto = desconto;
      r.totalComDesconto = NumericUtil.maxZero(NumericUtil.subtract(base, desconto));
      r.mensagem = "Cupom aplicado.";
    } catch (IllegalArgumentException e) {
      r.valido = false;
      r.mensagem = e.getMessage();
    }
    return r;
  }

  private UUID clientePeloTelefone(UUID tenantId, String telefone) {
    String normalizado = normalizePhone(telefone);
    if (normalizado == null) return null;
    return clienteRepository.findByTenantIdOrderByName(tenantId).stream()
        .filter(c -> Objects.equals(normalizePhone(c.getPhone()), normalizado))
        .map(Cliente::getId)
        .findFirst()
        .orElse(null);
  }

  /** Link para preencher a anamnese e assinar os termos depois de agendar. Por setter: o construtor nao muda. */
  private br.com.phdigitalcode.azzo.agenda.pro.saude.ContasDaCliente contasDaCliente;

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setContasDaCliente(br.com.phdigitalcode.azzo.agenda.pro.saude.ContasDaCliente contasDaCliente) {
    this.contasDaCliente = contasDaCliente;
  }

  public ServicoPublicBooking(
      TenantRepository tenantRepository,
      ServicoRepository servicoRepository,
      ServiceCategoryRepository serviceCategoryRepository,
      ProfissionalRepository profissionalRepository,
      AgendamentoRepository agendamentoRepository,
      AgendamentoItemRepository agendamentoItemRepository,
      ClienteRepository clienteRepository,
      AppointmentBookingFunnelEventRepository appointmentBookingFunnelEventRepository,
      TenantOperationalSettingsService tenantOperationalSettingsService,
      SpecialClosureService specialClosureService,
      NotificationService notificationService,
      TenantDepositPaymentService tenantDepositPaymentService,
      ProfissionalWorkingHourRepository profissionalWorkingHourRepository,
      AgendamentoQueryRepository agendamentoQueryRepository) {
    this.tenantRepository = tenantRepository;
    this.servicoRepository = servicoRepository;
    this.serviceCategoryRepository = serviceCategoryRepository;
    this.profissionalRepository = profissionalRepository;
    this.agendamentoRepository = agendamentoRepository;
    this.agendamentoItemRepository = agendamentoItemRepository;
    this.clienteRepository = clienteRepository;
    this.appointmentBookingFunnelEventRepository = appointmentBookingFunnelEventRepository;
    this.tenantOperationalSettingsService = tenantOperationalSettingsService;
    this.specialClosureService = specialClosureService;
    this.notificationService = notificationService;
    this.tenantDepositPaymentService = tenantDepositPaymentService;
    this.profissionalWorkingHourRepository = profissionalWorkingHourRepository;
    this.agendamentoQueryRepository = agendamentoQueryRepository;
  }

  @Transactional(readOnly = true)
  public List<PublicBookingDtos.PublicService> listarServicosAtivos(String slug) {
    Tenant tenant = obterTenantPorSlug(slug);
    // SEM profissional vinculado significa "qualquer profissional" — e o padrao de quem acabou de
    // cadastrar o servico, e e assim que a agenda, a lista de profissionais do link e a criacao do
    // agendamento ja tratam. Aqui ficava de fora (anyMatch numa lista vazia e falso), e o salao
    // novo via "nenhum servico disponivel" no proprio link publico (achado de 2026-09-20).
    boolean alguemAtende =
        profissionalRepository.findByTenantIdAndIsActiveTrue(tenant.getId()).stream()
            .anyMatch(ServicoPublicBooking::atendeNoLink);
    return servicoRepository.findByTenantId(tenant.getId()).stream()
        .filter(s -> s.isActive() && servicoTemQuemAtenda(s, alguemAtende))
        .map(this::toServicoResponse)
        .toList();
  }

  @Transactional(readOnly = true)
  public List<PublicBookingDtos.PublicProfessional> listarProfissionaisAtivos(String slug) {
    return listarProfissionaisAtivos(slug, null, null);
  }

  @Transactional(readOnly = true)
  public List<PublicBookingDtos.PublicProfessional> listarProfissionaisAtivos(String slug, String serviceId) {
    return listarProfissionaisAtivos(slug, serviceId, null);
  }

  @Transactional(readOnly = true)
  public List<PublicBookingDtos.PublicProfessional> listarProfissionaisAtivos(String slug, String serviceId, String serviceIds) {
    Tenant tenant = obterTenantPorSlug(slug);
    // Quem nao recebe agendamento continua na equipe, mas nao e opcao no link publico.
    List<Profissional> ativos = profissionalRepository.findByTenantIdAndIsActiveTrue(tenant.getId()).stream()
        .filter(Profissional::isAcceptsAppointments)
        .toList();
    List<Servico> selectedServices = resolveSelectedServices(tenant.getId(), serviceId, serviceIds);
    if (selectedServices.isEmpty()) {
      return ativos.stream().map(this::toProfissionalResponse).toList();
    }

    Set<UUID> allowedIds = ativos.stream().map(Profissional::getId).collect(Collectors.toSet());
    for (Servico servico : selectedServices) {
      if (servico.getProfissionais() == null || servico.getProfissionais().isEmpty()) continue;
      Set<UUID> serviceAllowedIds = servico.getProfissionais().stream()
          .filter(Profissional::isActive)
          .map(Profissional::getId)
          .collect(Collectors.toSet());
      allowedIds.retainAll(serviceAllowedIds);
    }

    return ativos.stream()
        .filter(profissional -> allowedIds.contains(profissional.getId()))
        .map(this::toProfissionalResponse)
        .toList();
  }

  @Transactional(readOnly = true)
  public PublicBookingDtos.AvailabilityResponse obterDisponibilidade(
      String slug, String date, String serviceId, String serviceIds, String professionalId) {
    Tenant tenant = obterTenantPorSlug(slug);
    LocalDate data = DataUtil.parseDataISO(date);
    if (data == null) throw new IllegalArgumentException("Data inválida");

    List<Servico> selectedServices = resolveSelectedServices(tenant.getId(), serviceId, serviceIds);
    if (selectedServices.isEmpty()) throw new IllegalArgumentException("Serviço não encontrado");

    UUID profissionalUuid = professionalId == null || professionalId.isBlank() ? null : UUID.fromString(professionalId);
    if (profissionalUuid != null) {
      Profissional profissional = profissionalRepository
          .findByIdAndTenantIdAndIsActiveTrue(profissionalUuid, tenant.getId())
          .filter(Profissional::isAcceptsAppointments)
          .orElse(null);
      if (profissional == null) throw new IllegalArgumentException("Profissional não encontrado");
      for (Servico servico : selectedServices) {
        if (servico.getProfissionais() != null
            && !servico.getProfissionais().isEmpty()
            && servico.getProfissionais().stream().noneMatch(p -> p.getId().equals(profissionalUuid))) {
          throw new IllegalArgumentException("Profissional não atende o serviço selecionado");
        }
      }
    }

    List<Agendamento> agendamentosDia = profissionalUuid == null
        ? agendamentoRepository.findByTenantIdAndDate(tenant.getId(), data)
        : agendamentoRepository.findByTenantIdAndDateAndProfessionalId(tenant.getId(), data, profissionalUuid);

    List<Agendamento> ativos = agendamentosDia.stream()
        .filter(a -> a.getStatus() != StatusAgendamento.CANCELLED)
        .toList();

    PublicBookingDtos.AvailabilityResponse resp = new PublicBookingDtos.AvailabilityResponse();
    resp.date = data.toString();
    // Usa isClosedAt para verificar fechamentos all_day e parciais (inclui profissional quando informado)
    if (specialClosureService.isClosedAt(tenant.getId(), profissionalUuid, data, null, null)) {
      return resp;
    }
    LocalTime[] janela = obterJanelaDia(tenant.getId(), data);
    if (janela == null) {
      return resp;
    }
    LocalTime cursor = janela[0];
    LocalTime fim = janela[1];
    long totalDuration = selectedServices.stream().mapToLong(Servico::getDuration).sum();
    // A jornada do profissional escolhido: o link nao pode oferecer o dia de folga dele.
    List<br.com.phdigitalcode.azzo.agenda.pro.entity.ProfissionalWorkingHour> jornada =
        profissionalUuid == null
            ? List.of()
            : profissionalWorkingHourRepository.listByProfessional(tenant.getId(), profissionalUuid);
    // Para o dia atual, nao exibe horarios que ja passaram
    LocalTime agora = data.isEqual(LocalDate.now(ZONE_BR)) ? LocalTime.now(ZONE_BR) : null;
    while (!cursor.plusMinutes(totalDuration).isAfter(fim)) {
      if (agora == null || cursor.isAfter(agora)) {
        PublicBookingDtos.AvailabilitySlot slot = new PublicBookingDtos.AvailabilitySlot();
        slot.time = cursor.format(TIME_FMT);
        LocalTime slotStart = cursor;
        LocalTime slotEnd = cursor.plusMinutes(totalDuration);
        slot.available =
            ativos.stream().noneMatch(a -> overlaps(a, slotStart, slotEnd))
                && JornadaDoProfissional.atende(jornada, data, slotStart, slotEnd);
        resp.slots.add(slot);
      }
      cursor = cursor.plusMinutes(30);
    }
    return resp;
  }

  @Transactional
  public PublicBookingDtos.PublicAppointmentResponse criarAgendamentoPublico(
      String slug, PublicBookingDtos.PublicAppointmentRequest request) {
    Tenant tenant = obterTenantPorSlug(slug);

    UUID professionalUuid = UUID.fromString(request.professionalId);
    LocalDate data = DataUtil.parseDataISO(request.date);
    if (data == null) throw new IllegalArgumentException("Data inválida");
    LocalTime startTime = parseTimeOrThrow(request.startTime);
    String normalizedStartTime = startTime.format(TIME_FMT);
    List<ResolvedPublicItem> selectedItems = resolveRequestItems(tenant.getId(), request);
    long totalDuration = selectedItems.stream()
        .mapToLong(item -> (long) item.service().getDuration() * item.quantity())
        .sum();
    LocalTime endTime = startTime.plusMinutes(totalDuration);
    // Horario que ja passou: a tela de horarios nao oferece, mas o POST aceitava — marcar ontem
    // pelo link criava um atendimento "pendente" no passado (analise de 2026-09-16, A3).
    if (data.atTime(startTime).atZone(ZONE_BR).isBefore(java.time.ZonedDateTime.now(ZONE_BR))) {
      throw new IllegalArgumentException("Esse horário já passou. Escolha outro horário.");
    }
    if (!tenantOperationalSettingsService.isBusinessOpenAt(tenant.getId(), data, startTime, endTime)) {
      throw new IllegalArgumentException("Salão fechado ou fora do horário de funcionamento.");
    }
    // Verificar fechamentos especiais (all_day e parciais, incluindo do profissional)
    if (specialClosureService.isClosedAt(tenant.getId(), professionalUuid, data, startTime, endTime)) {
      throw new IllegalArgumentException("Salão ou profissional com fechamento especial no horário informado");
    }

    Profissional profissional = profissionalRepository
        .findByIdAndTenantIdAndIsActiveTrue(professionalUuid, tenant.getId())
        .filter(Profissional::isAcceptsAppointments)
        .orElse(null);
    if (profissional == null) throw new IllegalArgumentException("Profissional não encontrado");
    for (ResolvedPublicItem item : selectedItems) {
      Servico servico = item.service();
      if (servico.getProfissionais() != null
          && !servico.getProfissionais().isEmpty()
          && servico.getProfissionais().stream().noneMatch(p -> p.getId().equals(professionalUuid))) {
        throw new IllegalArgumentException("Profissional não atende o serviço selecionado");
      }
    }

    if (!JornadaDoProfissional.atende(
        profissionalWorkingHourRepository.listByProfessional(tenant.getId(), professionalUuid),
        data,
        startTime,
        endTime)) {
      throw new IllegalArgumentException("O profissional não atende neste horário");
    }

    // Cupom (item 6): conferido antes de gravar; o uso e reservado depois que o agendamento existe.
    BigDecimal valorDosServicos = BigDecimal.ZERO;
    java.util.Map<UUID, BigDecimal> valorPorServico = new java.util.HashMap<>();
    for (ResolvedPublicItem item : selectedItems) {
      BigDecimal valorDoItem = NumericUtil.multiply(item.service().getPrice(), item.quantity());
      valorDosServicos = NumericUtil.add(valorDosServicos, valorDoItem);
      valorPorServico.merge(item.service().getId(), valorDoItem, BigDecimal::add);
    }
    var cupom = request.cupom == null || request.cupom.isBlank() || servicoDeCupons == null
        ? null : servicoDeCupons.buscarPorCodigoPublico(tenant.getId(), request.cupom);
    // Cupom de lista (V182): o desconto so cai nos servicos dela.
    java.util.Set<UUID> servicosDoCupom = cupom == null ? java.util.Set.of() : servicoDeCupons.servicosDoCupom(cupom);
    BigDecimal descontoDoCupom = cupom == null ? BigDecimal.ZERO
        : ServicoDeCupons.desconto(cupom, ServicoDeCupons.baseElegivel(servicosDoCupom, valorDosServicos, valorPorServico));
    List<BigDecimal> descontoPorItem = descontoPorItem(selectedItems, descontoDoCupom, servicosDoCupom);

    // O sinal exige CPF/CNPJ — conferido ANTES de gravar qualquer coisa. Com cupom, o sinal de cada servico
    // acompanha o desconto dele.
    BigDecimal depositAmount = sinalComDescontos(selectedItems, descontoPorItem);
    String cpfCnpjInformado =
        request.customerCpfCnpj != null && !request.customerCpfCnpj.isBlank()
            ? request.customerCpfCnpj.trim()
            : null;

    // Serializa marcacoes do mesmo profissional no mesmo dia (mesmo lock da agenda interna): duas
    // pessoas no link ao mesmo tempo nao pegam o mesmo horario.
    agendamentoQueryRepository.lockProfessionalDateForWrite(tenant.getId(), professionalUuid, data);

    // SOBREPOSICAO, e nao so o mesmo inicio: com 10:00-11:00 marcado, o POST aceitava 10:30
    // (analise de 2026-09-16, A3). E a mesma conta que a tela de horarios usa.
    boolean conflito =
        agendamentoRepository
            .findByTenantIdAndDateAndProfessionalId(tenant.getId(), data, professionalUuid)
            .stream()
            .filter(a -> a.getStatus() != StatusAgendamento.CANCELLED)
            .anyMatch(a -> overlaps(a, startTime, endTime));
    if (conflito) throw new IllegalArgumentException("Horário indisponível");

    String normalizedPhone = normalizePhone(request.customerPhone);
    if (normalizedPhone == null) throw new IllegalArgumentException("Telefone do cliente inválido");

    // O original faz clienteRepository.list("tenantId = ?1", tenant.id) (ordem nao especificada
    // pelo banco) e compara telefone normalizado sem variantes de DDI — nao usa o
    // findByTenantAndPhoneDigits (que expande variantes 55/sem-55) porque aquele existe para outro
    // fluxo. Aqui reusa-se findByTenantIdOrderByName (ordenado por nome) por nao existir no Spring
    // um equivalente exato "sem order by" — a ordem e irrelevante para a correcao (primeiro match
    // de telefone exato), so muda em qual duplicata seria escolhida se houvesse mais de um cliente
    // com o mesmo telefone, caso que ja seria uma inconsistencia de dados no original.
    Cliente cliente = clienteRepository
        .findByTenantIdOrderByName(tenant.getId())
        .stream()
        .filter(c -> Objects.equals(normalizePhone(c.getPhone()), normalizedPhone))
        .findFirst()
        .orElse(null);
    if (NumericUtil.isPositive(depositAmount)
        && cpfCnpjInformado == null
        && (cliente == null || cliente.getCpfCnpj() == null || cliente.getCpfCnpj().isBlank())) {
      throw new IllegalArgumentException(
          "Este agendamento exige sinal: informe o CPF/CNPJ do cliente para gerar o Pix.");
    }

    if (cliente == null) {
      cliente = new Cliente();
      cliente.setTenantId(tenant.getId());
      cliente.setName(request.customerName);
      cliente.setPhone(normalizedPhone);
      cliente.setEmail(request.customerEmail);
      cliente.setCpfCnpj(cpfCnpjInformado);
      cliente = clienteRepository.save(cliente);
    } else {
      // Cliente que JA EXISTE nao e reescrito por quem esta no link, que nao tem login: bastava
      // saber o telefone de alguem para trocar nome, e-mail e CPF do cadastro (analise de
      // 2026-09-16, A4). O que o salao ja sabe fica; so se preenche o que esta em branco.
      boolean completou = false;
      if ((cliente.getEmail() == null || cliente.getEmail().isBlank())
          && request.customerEmail != null
          && !request.customerEmail.isBlank()) {
        cliente.setEmail(request.customerEmail.trim());
        completou = true;
      }
      if ((cliente.getCpfCnpj() == null || cliente.getCpfCnpj().isBlank())
          && cpfCnpjInformado != null) {
        cliente.setCpfCnpj(cpfCnpjInformado);
        completou = true;
      }
      if (completou) cliente = clienteRepository.save(cliente);
    }

    Agendamento agendamento = new Agendamento();
    agendamento.setTenantId(tenant.getId());
    agendamento.setClientId(cliente.getId());
    agendamento.setProfessionalId(professionalUuid);
    agendamento.setDate(data);
    agendamento.setStartTime(normalizedStartTime);
    agendamento.setEndTime(endTime.format(TIME_FMT));
    agendamento.setStatus(StatusAgendamento.PENDING);
    agendamento = agendamentoRepository.save(agendamento);
    if (cupom != null) {
      // Reserva o uso agora: o limite total e o limite por cliente valem para o link tambem.
      var uso = servicoDeCupons.reservar(tenant.getId(), cupom.getId(), null, agendamento.getId(), cliente.getId(),
          valorDosServicos, valorPorServico);
      descontoDoCupom = uso.getValorDesconto();
      descontoPorItem = descontoPorItem(selectedItems, descontoDoCupom, servicosDoCupom);
      agendamento.setCupomId(cupom.getId());
      agendamento = agendamentoRepository.save(agendamento);
    }
    persistItems(agendamento, selectedItems, descontoPorItem);
    notificationService.registrarCriacaoAgendamento(
        tenant.getId(), agendamento.getId(), cliente.getId(), "APPOINTMENT_CREATED");

    PublicBookingDtos.PublicAppointmentResponse resp = new PublicBookingDtos.PublicAppointmentResponse();
    resp.appointmentId = agendamento.getId().toString();
    resp.status = agendamento.getStatus().name();
    resp.message = "Agendamento criado com sucesso.";
    if (cupom != null) resp.discountValue = descontoDoCupom;
    if (contasDaCliente != null) {
      try {
        // O link usa JDBC (ve so o que ja foi para o banco): sem o flush os itens do agendamento ainda estao so na
        // memoria da transacao e a conferencia de pendencias achava que nao havia servico, logo nenhuma exigencia.
        agendamentoItemRepository.flush();
        resp.linkDocumentos = contasDaCliente.linkParaAgendamentoOnline(tenant.getId(), cliente.getId(), agendamento.getId());
      } catch (Exception e) {
        // O link e uma ajuda: falhar aqui nao desfaz o agendamento, mas a causa fica no log.
        LOG.warn("Link da area da cliente nao gerado para o agendamento {}: {}", agendamento.getId(), e.toString());
      }
    }

    if (NumericUtil.isPositive(depositAmount)) {
      // O CPF ja foi conferido antes de gravar: e o do cadastro, ou o informado para quem nao tinha.
      AppointmentDeposit deposit = tenantDepositPaymentService.criarCobrancaSinal(
          tenant.getId(), agendamento.getId(), cliente, depositAmount,
          "Sinal de reserva - " + tenant.getName());

      resp.depositRequired = true;
      resp.depositValue = depositAmount;
      resp.depositPixPayload = deposit.getPixPayload();
      resp.depositExpiresAt = deposit.getExpiresAt() != null ? deposit.getExpiresAt().toString() : null;
    }

    return resp;
  }

  /** O sinal na mesma proporcao do desconto do cupom: 20% de desconto, 20% a menos de sinal. */
  static BigDecimal sinalComDesconto(BigDecimal sinal, BigDecimal valorDosServicos, BigDecimal desconto) {
    if (!NumericUtil.isPositive(sinal) || !NumericUtil.isPositive(desconto) || !NumericUtil.isPositive(valorDosServicos)) {
      return sinal;
    }
    BigDecimal fator = NumericUtil.maxZero(NumericUtil.subtract(valorDosServicos, desconto))
        .divide(valorDosServicos, 6, java.math.RoundingMode.HALF_UP);
    return sinal.multiply(fator).setScale(2, java.math.RoundingMode.HALF_UP);
  }

  /**
   * O desconto do cupom repartido pelos itens, na proporcao do valor de cada um. Cupom de lista (V182): so entre os
   * itens dos servicos dela. O ultimo item que recebe absorve o arredondamento; nenhum passa do proprio valor.
   */
  static List<BigDecimal> descontoPorItem(
      List<ResolvedPublicItem> items, BigDecimal desconto, java.util.Set<UUID> servicosDoCupom) {
    List<BigDecimal> resultado = new ArrayList<>();
    List<BigDecimal> brutos = new ArrayList<>();
    List<Boolean> recebe = new ArrayList<>();
    BigDecimal base = BigDecimal.ZERO;
    int ultimo = -1;
    for (int i = 0; i < items.size(); i++) {
      ResolvedPublicItem item = items.get(i);
      BigDecimal bruto = NumericUtil.multiply(item.service().getPrice(), item.quantity());
      boolean elegivel = servicosDoCupom == null || servicosDoCupom.isEmpty()
          || servicosDoCupom.contains(item.service().getId());
      brutos.add(bruto);
      recebe.add(elegivel);
      if (elegivel && NumericUtil.isPositive(bruto)) {
        base = NumericUtil.add(base, bruto);
        ultimo = i;
      }
    }
    BigDecimal total = desconto == null ? BigDecimal.ZERO : desconto.min(base);
    BigDecimal distribuido = BigDecimal.ZERO;
    for (int i = 0; i < items.size(); i++) {
      BigDecimal d;
      if (!recebe.get(i) || !NumericUtil.isPositive(total) || !NumericUtil.isPositive(base)) {
        d = NumericUtil.zero();
      } else if (i == ultimo) {
        d = NumericUtil.maxZero(NumericUtil.subtract(total, distribuido));
      } else {
        d = brutos.get(i).multiply(total).divide(base, 2, java.math.RoundingMode.HALF_UP);
      }
      // CHECK de appointment_items: desconto <= bruto.
      d = d.min(brutos.get(i));
      distribuido = NumericUtil.add(distribuido, d);
      resultado.add(d);
    }
    return resultado;
  }

  /** O sinal de cada servico na mesma proporcao do desconto que ele recebeu. */
  private BigDecimal sinalComDescontos(List<ResolvedPublicItem> items, List<BigDecimal> descontos) {
    BigDecimal total = BigDecimal.ZERO;
    for (int i = 0; i < items.size(); i++) {
      BigDecimal sinal = calcularValorSinal(List.of(items.get(i)));
      BigDecimal bruto = NumericUtil.multiply(items.get(i).service().getPrice(), items.get(i).quantity());
      total = NumericUtil.add(total, sinalComDesconto(sinal, bruto, descontos.get(i)));
    }
    return total;
  }

  private BigDecimal calcularValorSinal(List<ResolvedPublicItem> items) {
    BigDecimal total = BigDecimal.ZERO;
    for (ResolvedPublicItem item : items) {
      Servico servico = item.service();
      if (!servico.isRequiresDeposit() || servico.getDepositValue() == null) continue;
      BigDecimal itemTotal;
      if ("PERCENTUAL".equals(servico.getDepositType())) {
        BigDecimal base = NumericUtil.multiply(servico.getPrice(), item.quantity());
        itemTotal = NumericUtil.percentOf(base, servico.getDepositValue().doubleValue());
      } else {
        itemTotal = NumericUtil.multiply(servico.getDepositValue(), item.quantity());
      }
      total = NumericUtil.add(total, itemTotal);
    }
    return total;
  }

  @Transactional
  public PublicBookingDtos.BookingFunnelEventResponse registrarEventoFunil(
      String slug, PublicBookingDtos.BookingFunnelEventRequest request) {
    if (request == null) throw new IllegalArgumentException("Payload do evento de funil obrigatório.");
    Tenant tenant = obterTenantPorSlug(slug);

    UUID sessionId = parseUuidOrThrow(request.sessionId, "sessionId invalido.");
    BookingFunnelStage stage = BookingFunnelStage.from(request.stage);
    Instant occurredAt = parseInstantOrNow(request.occurredAt);

    AppointmentBookingFunnelEvent event = new AppointmentBookingFunnelEvent();
    event.setId(UUID.randomUUID());
    event.setTenantId(tenant.getId());
    event.setSessionId(sessionId);
    event.setStage(stage);
    event.setOccurredAt(occurredAt);
    event.setCreatedAt(Instant.now());
    event = appointmentBookingFunnelEventRepository.save(event);

    PublicBookingDtos.BookingFunnelEventResponse response = new PublicBookingDtos.BookingFunnelEventResponse();
    response.sessionId = sessionId.toString();
    response.stage = stage.name();
    response.recordedAt = event.getCreatedAt().toString();
    return response;
  }

  /**
   * Lista datas indisponiveis (fechamentos especiais all_day do salao). Retorna apenas datas, sem
   * motivo nem professionalId — seguro para o calendario publico.
   */
  @Transactional(readOnly = true)
  public List<LocalDate> listarDatasIndisponiveis(String slug, LocalDate from, LocalDate to) {
    Tenant tenant = obterTenantPorSlug(slug);
    return specialClosureService.listarDatasIndisponiveis(tenant.getId(), from, to);
  }

  /**
   * Alguem pode fazer este servico pelo link? Sem vinculo, qualquer profissional que atenda serve;
   * com vinculo, pelo menos um dos vinculados precisa atender (vinculado so a quem nao recebe
   * agendamento, o cliente escolheria e nao acharia profissional).
   */
  private static boolean servicoTemQuemAtenda(Servico servico, boolean alguemAtendeNoSalao) {
    if (servico.getProfissionais() == null || servico.getProfissionais().isEmpty()) {
      return alguemAtendeNoSalao;
    }
    return servico.getProfissionais().stream().anyMatch(ServicoPublicBooking::atendeNoLink);
  }

  /** Pode ser escolhido no link publico: ativo e aceitando agendamento. */
  private static boolean atendeNoLink(Profissional profissional) {
    return profissional.isActive() && profissional.isAcceptsAppointments();
  }

  private Tenant obterTenantPorSlug(String slug) {
    return tenantRepository.findBySlug(slug)
        .orElseThrow(() -> new IllegalArgumentException("Salão não encontrado"));
  }

  /**
   * Grava os itens com o desconto do cupom repartido pelo valor de cada um (o ultimo absorve o arredondamento).
   * A comanda do atendimento recebe o preco ja com desconto (precoAcordadoPorUnidade).
   */
  private void persistItems(Agendamento appointment, List<ResolvedPublicItem> items, List<BigDecimal> descontos) {
    if (appointment == null || appointment.getId() == null || items == null || items.isEmpty()) return;
    boolean exists = agendamentoItemRepository.existsByAppointmentId(appointment.getId());
    if (exists) return;

    List<AgendamentoItem> persistedItems = new ArrayList<>();
    for (int indice = 0; indice < items.size(); indice++) {
      ResolvedPublicItem resolvedItem = items.get(indice);
      AgendamentoItem item = new AgendamentoItem();
      item.setTenantId(appointment.getTenantId());
      item.setAppointmentId(appointment.getId());
      item.setServiceId(resolvedItem.service().getId());
      item.setService(resolvedItem.service());
      item.setQuantity(resolvedItem.quantity());
      item.setUnitPrice(resolvedItem.service().getPrice());
      item.setGrossAmount(NumericUtil.multiply(resolvedItem.service().getPrice(), resolvedItem.quantity()));
      // CHECK de appointment_items: desconto <= bruto e total = bruto - desconto.
      BigDecimal descontoDoItem = descontos == null ? NumericUtil.zero() : descontos.get(indice).min(item.getGrossAmount());
      item.setDiscountAmount(descontoDoItem);
      item.setTotalPrice(NumericUtil.subtract(item.getGrossAmount(), descontoDoItem));
      item = agendamentoItemRepository.save(item);
      persistedItems.add(item);
    }
    // TROCAR a lista quebrava TODO agendamento pelo link publico: `Agendamento.items` e
    // `orphanRemoval = true`, e o Hibernate recusa no flush uma colecao com orfaos que deixou de
    // ser a mesma instancia ("A collection with orphan deletion was no longer referenced by the
    // owning entity instance"). O agendamento nem chegava a existir: a transacao caia inteira e o
    // cliente lia "Ocorreu um erro inesperado" (achado na jornada de usuario de 2026-09-17).
    // A colecao aqui esta sempre vazia — `exists` acima devolve antes quando ja ha item.
    if (appointment.getItems() == null) {
      appointment.setItems(new ArrayList<>(persistedItems));
      return;
    }
    appointment.getItems().clear();
    appointment.getItems().addAll(persistedItems);
  }

  private List<Servico> resolveSelectedServices(UUID tenantId, String serviceId, String serviceIds) {
    List<UUID> ids = parseServiceIds(serviceId, serviceIds);
    if (ids.isEmpty()) return List.of();

    List<Servico> services = new ArrayList<>();
    for (UUID id : ids) {
      Servico servico = servicoRepository.findByIdAndTenantId(id, tenantId).orElse(null);
      if (servico == null || !servico.isActive()) {
        throw new IllegalArgumentException("Serviço não encontrado");
      }
      services.add(servico);
    }
    return services;
  }

  private List<ResolvedPublicItem> resolveRequestItems(UUID tenantId, PublicBookingDtos.PublicAppointmentRequest request) {
    List<PublicBookingDtos.ItemRequest> requestedItems =
        request.items != null && !request.items.isEmpty() ? request.items : fallbackSingleItem(request);

    List<ResolvedPublicItem> resolvedItems = new ArrayList<>();
    for (PublicBookingDtos.ItemRequest item : requestedItems) {
      if (item == null || item.serviceId == null || item.serviceId.isBlank()) {
        throw new IllegalArgumentException("Item de agendamento inválido");
      }
      UUID serviceId = UUID.fromString(item.serviceId);
      Servico servico = servicoRepository.findByIdAndTenantId(serviceId, tenantId)
          .filter(Servico::isActive)
          .orElse(null);
      if (servico == null) throw new IllegalArgumentException("Serviço não encontrado");
      int quantity = item.quantity <= 0 ? 1 : item.quantity;
      resolvedItems.add(new ResolvedPublicItem(servico, quantity));
    }
    return resolvedItems;
  }

  private List<PublicBookingDtos.ItemRequest> fallbackSingleItem(PublicBookingDtos.PublicAppointmentRequest request) {
    if (request.serviceId == null || request.serviceId.isBlank()) {
      throw new IllegalArgumentException("Agendamento deve informar ao menos um item");
    }
    PublicBookingDtos.ItemRequest item = new PublicBookingDtos.ItemRequest();
    item.serviceId = request.serviceId;
    item.quantity = 1;
    return List.of(item);
  }

  private List<UUID> parseServiceIds(String serviceId, String serviceIds) {
    if (serviceIds != null && !serviceIds.isBlank()) {
      return Arrays.stream(serviceIds.split(","))
          .map(String::trim)
          .filter(value -> !value.isBlank())
          .map(UUID::fromString)
          .distinct()
          .toList();
    }
    if (serviceId == null || serviceId.isBlank()) return List.of();
    return List.of(UUID.fromString(serviceId));
  }

  private LocalTime[] obterJanelaDia(UUID tenantId, LocalDate data) {
    SalonDtos.BusinessHour businessHour = tenantOperationalSettingsService.getBusinessHourForDate(tenantId, data);
    if (businessHour == null || !businessHour.enabled) {
      return null;
    }
    return new LocalTime[] {LocalTime.parse(businessHour.open), LocalTime.parse(businessHour.close)};
  }

  private boolean overlaps(Agendamento agendamento, LocalTime slotStart, LocalTime slotEnd) {
    try {
      LocalTime existingStart = LocalTime.parse(agendamento.getStartTime());
      LocalTime existingEnd = LocalTime.parse(agendamento.getEndTime());
      return existingStart.isBefore(slotEnd) && existingEnd.isAfter(slotStart);
    } catch (Exception e) {
      return false;
    }
  }

  private String normalizePhone(String phone) {
    if (phone == null) return null;
    String digits = phone.replaceAll("\\D", "");
    // Mesma regra do cadastro (TelefoneBr): 13 digitos sem o 55 nao e celular e nao recebe WhatsApp.
    return br.com.phdigitalcode.azzo.agenda.pro.util.TelefoneBr.valido(digits) ? digits : null;
  }

  private LocalTime parseTimeOrThrow(String value) {
    try {
      return LocalTime.parse(value);
    } catch (Exception e) {
      throw new IllegalArgumentException("Horário inicial inválido");
    }
  }

  private UUID parseUuidOrThrow(String value, String message) {
    try {
      return UUID.fromString(value);
    } catch (Exception e) {
      throw new IllegalArgumentException(message);
    }
  }

  private Instant parseInstantOrNow(String value) {
    if (value == null || value.isBlank()) return Instant.now();
    try {
      return Instant.parse(value);
    } catch (Exception e) {
      return Instant.now();
    }
  }

  /** So o que a tela de agendar mostra (inclui o sinal, que o cliente precisa saber). */
  private PublicBookingDtos.PublicService toServicoResponse(Servico s) {
    PublicBookingDtos.PublicService r = new PublicBookingDtos.PublicService();
    r.id = s.getId().toString();
    r.name = s.getName();
    r.description = s.getDescription();
    r.duration = s.getDuration();
    r.price = s.getPrice();
    r.category = resolveCategoryName(s.getCategoryId());
    r.requiresDeposit = s.isRequiresDeposit();
    r.depositType = s.getDepositType();
    r.depositValue = s.getDepositValue();
    return r;
  }

  private String resolveCategoryName(UUID categoryId) {
    if (categoryId == null) return null;
    return serviceCategoryRepository.findById(categoryId).map(c -> c.getName()).orElse(null);
  }

  /** So o que a tela de agendar mostra. Nada de e-mail, telefone, comissao ou id interno. */
  private PublicBookingDtos.PublicProfessional toProfissionalResponse(Profissional p) {
    PublicBookingDtos.PublicProfessional r = new PublicBookingDtos.PublicProfessional();
    r.id = p.getId().toString();
    r.name = p.getName();
    // So URL: a chave do storage no <img> era foto quebrada. Sem o servico (teste), so a URL de fora.
    r.avatar = fotos != null
        ? fotos.url(p.getTenantId(), p.getAvatar())
        : (p.getAvatar() != null && p.getAvatar().startsWith("http") ? p.getAvatar() : null);
    if (p.getSpecialties() != null) {
      r.specialties = p.getSpecialties().stream().map(Specialty::getName).sorted().toList();
    }
    return r;
  }

  private record ResolvedPublicItem(Servico service, int quantity) {}
}
