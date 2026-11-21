import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import 'package:share_plus/share_plus.dart';

import '../../../api/api.dart' as api;
import '../../../api/client.dart';
import '../../../api/models.dart';
import '../../../labels.dart';
import '../../../money.dart';
import '../../../share_links.dart';
import '../../../state/auth.dart';
import '../../../ui/applicability_sheet.dart';
import '../../../ui/file_pick.dart';
import '../../../ui/property_type_picker.dart';
import '../../../ui/widgets.dart';
import '../expediente_detail_screen.dart';

class SummaryTab extends StatefulWidget {
  const SummaryTab({super.key, required this.ctx});
  final ExpedienteCtx ctx;

  @override
  State<SummaryTab> createState() => _SummaryTabState();
}

class _SummaryTabState extends State<SummaryTab> {
  PublicLinkStatus? linkStatus;
  bool busy = false;
  // Controles de cambios #14 y #22: documentos pendientes de entrega y servicios del inmueble.
  int? pendingDocs;
  // Servicios (CC#22), precio sugerido por el cliente (CC#34) y datos de contacto (CC#39).
  Json? clientData;
  String? get services => clientData?['availableServices'] as String?;

  ExpedienteResponse get e => widget.ctx.expediente;

  @override
  void initState() {
    super.initState();
    loadLink();
    loadExtras();
  }

  Future<void> loadExtras() async {
    try {
      final docs = await api.listDocuments(e.id);
      final data = await api.getClientData(e.id);
      if (!mounted) return;
      setState(() {
        pendingDocs = docs.where((d) => d.markedPending).length;
        clientData = data;
      });
    } catch (_) {}
  }

  Future<void> loadLink() async {
    try {
      final s = await api.getPublicLinkStatus(e.id);
      if (mounted) setState(() => linkStatus = s);
    } catch (_) {}
  }

  Future<void> run(Future<void> Function() action, String success) async {
    setState(() => busy = true);
    try {
      await action();
      if (mounted) showToast(context, success);
      await widget.ctx.reload();
    } catch (err) {
      if (mounted) showToast(context, errorText(err));
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> generateLink() async {
    setState(() => busy = true);
    try {
      final link = await api.generatePublicLink(e.id);
      widget.ctx.setFreshPublicLink(frontendLink(link.url, 'carga'));
      if (mounted) showToast(context, 'Liga generada. Cópiala y compártela con el cliente; cualquier liga anterior dejó de funcionar.');
      await loadLink();
      await widget.ctx.reload();
    } catch (err) {
      if (mounted) showToast(context, errorText(err));
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final auth = context.watch<AuthState>();
    final c = context.c;
    final newLink = widget.ctx.freshPublicLink;
    final ls = linkStatus;
    final linkState = ls == null
        ? ('Sin liga', Tone.neutral)
        : ls.usable
        ? ('Activa', Tone.success)
        : ls.revokedAt != null
        ? ('Revocada', Tone.danger)
        : ('Vencida', Tone.warning);

    return TabBody(
      onRefresh: widget.ctx.reload,
      children: [
        AppCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const CardHeader(
                title: 'Datos del expediente',
                description: 'Cualquier corrección queda en la bitácora con quién la hizo y por qué; si ya había un contrato sin firmar, se genera una versión nueva.',
              ),
              FieldGrid(
                children: [
                  FieldView('Asesor asignado', e.assignedAdvisorName ?? 'Sin asesor asignado', upper: true),
                  FieldView('Operación', label(operationLabels, e.operationType), upper: true),
                  FieldView('Tipo de cliente', label(personTypeLabels, e.personType), upper: true),
                  FieldView('Quién firma', label(signerCharacterLabels, e.signerCharacter), upper: true),
                  FieldView('Acreditación de la propiedad', label(accreditationLabels, e.accreditationType), upper: true),
                  FieldView('Tipo de inmueble', e.propertyTypeLabel ?? label(propertyTypeLabels, e.propertyCaseType), upper: true),
                  FieldView('Régimen de condominio', e.condominiumRegime ? 'Sí' : 'No', upper: true),
                  FieldView('Situación jurídica', label(legalStatusLabels, e.declaredLegalStatus), upper: true),
                  FieldView('Domicilio del inmueble', (e.propertyAddress?.isNotEmpty ?? false) ? e.propertyAddress : 'Se tomará de la escritura o el predial', upper: true),
                  // CC#49: nombre y clave de la propiedad; si faltan se dice que están pendientes.
                  FieldView('Nombre de la propiedad (lo ve el cliente)', (e.propertyReference?.isNotEmpty ?? false) ? e.propertyReference : 'Pendiente', upper: true),
                  FieldView('Clave de la propiedad', (e.propertyKey?.isNotEmpty ?? false) ? e.propertyKey : 'Pendiente de asignar', upper: true),
                  FieldView('Servicios con los que cuenta', (services?.trim().isNotEmpty ?? false) ? services : 'Sin capturar (Datos del contrato)', upper: true),
                  if (e.operationType != 'RENT')
                    FieldView(
                      'Precio de venta sugerido por el cliente',
                      clientData?['suggestedPrice'] != null && clientData?['suggestedPrice'] != ''
                          ? '${formatMoneyWithCurrency(clientData!['suggestedPrice'])} (informativo)'
                          : 'El cliente no lo indicó',
                      upper: true,
                    ),
                  FieldView('Documentos pendientes de entrega',
                      pendingDocs == null ? '—' : (pendingDocs == 0 ? 'Ninguno' : '$pendingDocs (no bloquean el avance)'), upper: true),
                  FieldView('Creado', formatDateTime(e.createdAt), upper: true),
                  FieldView('Última actualización', formatDateTime(e.updatedAt), upper: true),
                  if (e.decisionReason != null) FieldView('Motivo de la decisión', e.decisionReason, upper: true),
                ],
              ),
              if (auth.can('EXPEDIENT_EDIT') || auth.can('EXPEDIENT_ADVISOR_ASSIGN')) ...[
                const SizedBox(height: 14),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    if (auth.can('EXPEDIENT_EDIT') && e.correctable)
                      Btn('Corregir datos', icon: Icons.edit_outlined, small: true, variant: BtnVariant.secondary, onPressed: () => _correct(context)),
                    // Control de Cambios #26: un registro anterior al catálogo queda pendiente hasta que se clasifica.
                    if (auth.can('EXPEDIENT_EDIT'))
                      Btn(
                        e.propertySubtypeId == null ? 'Clasificar tipo de inmueble' : 'Cambiar tipo de inmueble',
                        icon: Icons.home_work_outlined,
                        small: true,
                        variant: e.propertySubtypeId == null ? BtnVariant.primary : BtnVariant.secondary,
                        onPressed: () => _classify(context),
                      ),
                    // Control de Cambios #24: el administrador o directivo cambia el asesor en cualquier etapa.
                    if (auth.can('EXPEDIENT_ADVISOR_ASSIGN'))
                      Btn('Cambiar asesor', icon: Icons.manage_accounts_outlined, small: true, variant: BtnVariant.secondary, onPressed: () => _changeAdvisor(context)),
                  ],
                ),
              ],
            ],
          ),
        ),
        if (auth.can('PROPERTY_VIEW')) _ListingLinkCard(expedienteId: e.id),
        _PrivacyCard(ctx: widget.ctx),
        if (auth.can('PUBLIC_LINK_GENERATE')) _DocumentTimingCard(ctx: widget.ctx),
        AppCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const CardHeader(
                title: 'Liga del cliente',
                description: 'El cliente no tiene cuenta: entra con esta liga. Cada liga vence y solo la más reciente funciona. Por seguridad solo se muestra al generarla.',
              ),
              Wrap(
                spacing: 8,
                runSpacing: 4,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  AppBadge(linkState.$1, tone: linkState.$2),
                  if (ls?.expiresAt != null && ls!.usable) MutedText('Vence el ${formatDate(ls.expiresAt)}', size: 12.5),
                  if (ls?.lastUsedAt != null) MutedText('· Último acceso: ${formatDateTime(ls!.lastUsedAt)}', size: 12.5),
                ],
              ),
              if (newLink != null) ...[
                const SizedBox(height: 12),
                Container(
                  padding: const EdgeInsets.fromLTRB(12, 4, 4, 4),
                  decoration: BoxDecoration(
                    color: c.appBg,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: c.border),
                  ),
                  child: Row(
                    children: [
                      Expanded(
                        child: SelectableText(
                          newLink,
                          maxLines: 2,
                          style: TextStyle(fontFamily: 'GeistMono', fontSize: 12, color: c.fg),
                        ),
                      ),
                      IconButton(tooltip: 'Copiar liga', icon: const Icon(Icons.copy, size: 18), onPressed: () => copyText(context, newLink, 'Liga copiada.')),
                    ],
                  ),
                ),
                const SizedBox(height: 10),
                _ShareMessage(message: uploadLinkMessage(uploadLinkIdentifier(e), newLink), phone: clientData?['phone'] as String?, subject: 'Liga de tu expediente ${e.folio}'),
              ],
              if (auth.can('PUBLIC_LINK_GENERATE')) ...[
                const SizedBox(height: 12),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    Btn(ls != null ? 'Generar liga nueva' : 'Generar liga', icon: Icons.link, small: true, loading: busy, onPressed: generateLink),
                    if (ls?.usable ?? false)
                      Btn(
                        'Revocar liga',
                        icon: Icons.link_off,
                        small: true,
                        variant: BtnVariant.danger,
                        onPressed: busy
                            ? null
                            : () async {
                                if (!await confirmDialog(
                                  context,
                                  title: '¿Revocar la liga?',
                                  message: 'El cliente ya no podrá entrar con ella.',
                                  confirmLabel: 'Revocar',
                                  danger: true,
                                )) {
                                  return;
                                }
                                await run(() => api.revokePublicLink(e.id), 'Liga revocada: el cliente ya no puede entrar con ella.');
                                widget.ctx.setFreshPublicLink(null);
                                loadLink();
                              },
                      ),
                  ],
                ),
              ],
              const SizedBox(height: 10),
              const MutedText('Al abrirla, el cliente ve su nombre y el domicilio del inmueble parcialmente ocultos para confirmar que es su expediente.', size: 12),
            ],
          ),
        ),
        if (e.status == 'DOCUMENTS_APPROVED' && auth.can('RECEPTION_SIGN'))
          AppCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const CardHeader(title: 'Recepción documental', description: 'Todos los documentos obligatorios están aceptados. Firma la recepción para pasar al contrato.'),
                Btn('Firmar recepción', icon: Icons.draw_outlined, loading: busy, onPressed: () => run(() => api.signReception(e.id), 'Recepción firmada.')),
              ],
            ),
          ),
        if (auth.can('PROPERTY_DECIDE') && (e.correctable || e.status == 'CONTRACT_SIGNED') && e.status != 'DRAFT')
          AppCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                CardHeader(
                  title: 'Decisión sobre el inmueble',
                  description: e.status == 'CONTRACT_SIGNED'
                      ? 'El contrato está firmado por todas las partes: ya se puede aceptar el inmueble.'
                      : 'Para aceptar el inmueble primero debe estar firmado el contrato de intermediación. Rechazarlo es posible en cualquier momento.',
                ),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    if (e.status == 'CONTRACT_SIGNED')
                      Btn('Aceptar inmueble', icon: Icons.thumb_up_outlined, loading: busy, onPressed: () => run(() => api.acceptProperty(e.id), 'Inmueble aceptado.')),
                    Btn(
                      'Rechazar inmueble',
                      icon: Icons.thumb_down_outlined,
                      variant: BtnVariant.danger,
                      onPressed: busy
                          ? null
                          : () async {
                              final reason = await askReason(
                                context,
                                title: 'Rechazar inmueble',
                                label: 'Motivo del rechazo',
                                minLength: 5,
                                danger: true,
                                confirmLabel: 'Rechazar',
                              );
                              if (reason != null) await run(() => api.rejectProperty(e.id, reason), 'Inmueble rechazado.');
                            },
                    ),
                  ],
                ),
              ],
            ),
          ),
      ],
    );
  }

  Future<void> _correct(BuildContext context) async {
    final config = <String, Object?>{
      'personType': e.personType,
      'signedByAttorney': e.signedByAttorney,
      'accreditationType': e.accreditationType,
      'condominiumRegime': e.condominiumRegime,
      'propertySubtypeId': e.propertySubtypeId,
      'propertyTypeDetail': e.propertyTypeDetail ?? '',
      'operationType': e.operationType,
      'declaredLegalStatus': e.declaredLegalStatus,
      'propertyAddress': e.propertyAddress ?? '',
      'propertyReference': e.propertyReference ?? '',
    };
    // CC#39: datos de contacto del cliente que también se corrigen desde este menú.
    final initialContact = {
      'email': (clientData?['email'] as String?) ?? '',
      'phone': (clientData?['phone'] as String?) ?? '',
      'notificationAddress': (clientData?['notificationAddress'] as String?) ?? '',
    };
    final contact = {...initialContact};
    String? emailError() {
      final email = contact['email']!.trim();
      if (email.isNotEmpty && !_emailPattern.hasMatch(email)) return 'Escribe un correo válido, por ejemplo nombre@correo.com.';
      if (email.isEmpty && initialContact['email']!.trim().isNotEmpty) return 'El correo no se puede dejar vacío; escribe el correcto.';
      return null;
    }

    var reason = '';
    var saving = false;
    await showAppSheet(
      context,
      title: 'Corregir datos del expediente',
      builder: (ctx, setSheet) => Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Notice(
            tone: Tone.warning,
            text:
                'Si cambias el tipo de persona o la acreditación, la lista de documentos se recalcula. Si ya había un contrato sin firmar, queda sin efecto y hay que generar una versión nueva. Para cambiar el tipo de persona, primero ajusta los participantes.',
          ),
          const SizedBox(height: 14),
          AppSelect<String>(
            label: 'Tipo de cliente',
            value: config['personType'] as String,
            options: optionsOf(personTypeLabels),
            onChanged: (v) => setSheet(() => config['personType'] = v),
          ),
          const SizedBox(height: 12),
          AppSelect<String>(
            label: 'Acreditación de la propiedad',
            value: config['accreditationType'] as String,
            options: optionsOf(accreditationLabels),
            onChanged: (v) => setSheet(() => config['accreditationType'] = v),
          ),
          const SizedBox(height: 12),
          PropertyTypePicker(
            subtypeId: config['propertySubtypeId'] as String?,
            detail: config['propertyTypeDetail'] as String? ?? '',
            currentLabel: e.propertyTypeLabel,
            onChanged: (id, detail, _) => setSheet(() {
              config['propertySubtypeId'] = id;
              config['propertyTypeDetail'] = detail;
            }),
          ),
          const SizedBox(height: 12),
          AppSelect<String>(
            label: 'Operación',
            value: config['operationType'] as String,
            options: optionsOf(operationLabels),
            onChanged: (v) => setSheet(() => config['operationType'] = v),
          ),
          const SizedBox(height: 12),
          AppSelect<String>(
            label: 'Situación jurídica declarada',
            value: config['declaredLegalStatus'] as String,
            options: optionsOf(legalStatusLabels),
            onChanged: (v) => setSheet(() => config['declaredLegalStatus'] = v),
          ),
          const SizedBox(height: 12),
          AppTextField(label: 'Domicilio del inmueble', value: config['propertyAddress'] as String, maxLines: 2, onChanged: (v) => config['propertyAddress'] = v),
          const SizedBox(height: 12),
          AppTextField(
            label: 'Nombre o referencia del inmueble (lo ve el cliente)',
            value: config['propertyReference'] as String,
            maxLength: 120,
            hint: 'Ej. Casa Las Flores',
            helper: 'Ayuda al cliente a reconocer su liga y la identifica al compartirla por WhatsApp. No cambia el contrato.',
            onChanged: (v) => config['propertyReference'] = v,
          ),
          const SizedBox(height: 6),
          ToggleRow(label: 'Régimen de condominio', value: config['condominiumRegime'] == true, onChanged: (v) => setSheet(() => config['condominiumRegime'] = v)),
          if (config['personType'] == 'FISICA')
            ToggleRow(label: 'Firma un apoderado', value: config['signedByAttorney'] == true, onChanged: (v) => setSheet(() => config['signedByAttorney'] = v)),
          const SizedBox(height: 10),
          Divider(color: ctx.c.border),
          const SizedBox(height: 6),
          Text('Datos de contacto del cliente', style: TextStyle(fontWeight: FontWeight.w600, color: ctx.c.fg)),
          const SizedBox(height: 10),
          AppTextField(
            label: 'Correo electrónico',
            value: contact['email'],
            keyboardType: TextInputType.emailAddress,
            error: emailError(),
            helper: 'Es el correo de contacto del cliente; no cambia el acceso de ningún usuario del sistema.',
            onChanged: (v) => setSheet(() => contact['email'] = v),
          ),
          const SizedBox(height: 12),
          AppTextField(label: 'Teléfono', value: contact['phone'], keyboardType: TextInputType.phone, onChanged: (v) => contact['phone'] = v),
          const SizedBox(height: 12),
          AppTextField(label: 'Domicilio para notificaciones', value: contact['notificationAddress'], maxLines: 2, onChanged: (v) => contact['notificationAddress'] = v),
          const SizedBox(height: 12),
          AppTextField(
            label: 'Motivo de la corrección',
            maxLines: 2,
            hint: 'Ej. El cliente aclaró que la propiedad se acredita con contrato privado.',
            onChanged: (v) => setSheet(() => reason = v),
          ),
        ],
      ),
      footer: (ctx, setSheet) => [
        Btn('Cancelar', variant: BtnVariant.ghost, onPressed: () => Navigator.pop(ctx)),
        Btn(
          'Guardar corrección',
          loading: saving,
          onPressed: reason.trim().length < 5 || emailError() != null
              ? null
              : () async {
                  setSheet(() => saving = true);
                  // Solo los datos de contacto que cambiaron; el correo del cliente no toca ninguna cuenta del personal.
                  final changed = {
                    for (final k in contact.keys)
                      if (contact[k]!.trim() != initialContact[k]!.trim()) k: contact[k]!.trim(),
                  };
                  await run(() async {
                    await api.correctExpediente(e.id, {...config, 'propertyReference': (config['propertyReference'] as String).trim()}, reason.trim());
                    if (changed.isNotEmpty) await api.updateClientData(e.id, {...changed, 'reason': reason.trim()});
                    final data = await api.getClientData(e.id);
                    if (mounted) setState(() => clientData = data);
                  }, 'Datos corregidos y registrados en la bitácora.');
                  if (ctx.mounted) Navigator.pop(ctx);
                },
        ),
      ],
    );
  }

  /// Control de Cambios #26: clasificar (o cambiar) el tipo de inmueble sin la corrección completa. El servidor
  /// lo rechaza si cambia los documentos que se piden o el modelo de contrato.
  Future<void> _classify(BuildContext context) async {
    String? subtypeId = e.propertySubtypeId;
    var detail = e.propertyTypeDetail ?? '';
    var reason = '';
    var saving = false;
    await showAppSheet(
      context,
      title: 'Tipo de inmueble',
      builder: (ctx, setSheet) => Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        if (e.propertyTypeLabel != null) ...[MutedText('Actual: ${e.propertyTypeLabel}'), const SizedBox(height: 12)],
        PropertyTypePicker(
          subtypeId: subtypeId,
          detail: detail,
          currentLabel: e.propertyTypeLabel,
          onChanged: (id, d, _) => setSheet(() {
            subtypeId = id;
            detail = d;
          }),
        ),
        const SizedBox(height: 12),
        AppTextField(label: 'Motivo (opcional)', maxLines: 2, hint: 'Ej. La escritura indica uso habitacional.', onChanged: (v) => reason = v),
        const SizedBox(height: 8),
        const MutedText('Queda en el historial. Si el nuevo tipo cambia los documentos o el modelo de contrato, hazlo desde "Corregir datos".'),
      ]),
      footer: (ctx, setSheet) => [
        Btn('Cancelar', variant: BtnVariant.ghost, onPressed: () => Navigator.pop(ctx)),
        Btn(
          'Guardar',
          loading: saving,
          onPressed: subtypeId == null || (subtypeId == e.propertySubtypeId && detail == (e.propertyTypeDetail ?? ''))
              ? null
              : () async {
                  setSheet(() => saving = true);
                  await run(() => api.classifyExpedienteProperty(e.id, subtypeId!, detail.trim().isEmpty ? null : detail.trim(), reason.trim()),
                      'Tipo de inmueble actualizado; quedó en el historial.');
                  if (ctx.mounted) Navigator.pop(ctx);
                },
        ),
      ],
    );
  }

  /// Control de Cambios #24: queda en el historial con el asesor anterior, el nuevo, quién y cuándo.
  Future<void> _changeAdvisor(BuildContext context) async {
    List<AdvisorOption> advisors;
    try {
      advisors = await api.listAssignableAdvisors();
    } catch (err) {
      if (context.mounted) showToast(context, errorText(err));
      return;
    }
    if (!context.mounted) return;
    var advisorId = e.assignedAdvisorId ?? '';
    var reason = '';
    var saving = false;
    await showAppSheet(
      context,
      title: 'Cambiar asesor asignado',
      builder: (ctx, setSheet) => Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          AppSelect<String>(
            label: 'Asesor asignado',
            value: advisorId,
            options: [
              (value: '', label: 'Selecciona un asesor'),
              for (final a in advisors) (value: a.id, label: a.roleCode == 'ADVISOR' ? a.name : '${a.name} (${label(roleLabels, a.roleCode)})'),
            ],
            onChanged: (v) => setSheet(() => advisorId = v),
          ),
          const SizedBox(height: 12),
          AppTextField(label: 'Motivo (opcional)', maxLines: 2, maxLength: 500, hint: 'Ej. El asesor anterior dejó la zona.', onChanged: (v) => reason = v),
          const SizedBox(height: 6),
          const MutedText('El cambio queda en el historial del expediente con el asesor anterior, el nuevo, quién lo hizo y la fecha.', size: 12),
        ],
      ),
      footer: (ctx, setSheet) => [
        Btn('Cancelar', variant: BtnVariant.ghost, onPressed: () => Navigator.pop(ctx)),
        Btn(
          'Guardar',
          loading: saving,
          onPressed: advisorId.isEmpty || advisorId == e.assignedAdvisorId
              ? null
              : () async {
                  setSheet(() => saving = true);
                  await run(() => api.assignAdvisor(e.id, advisorId, reason.trim()), 'Asesor cambiado; quedó registrado en el historial.');
                  if (ctx.mounted) Navigator.pop(ctx);
                },
        ),
      ],
    );
  }
}

final _emailPattern = RegExp(r'^[^\s@]+@[^\s@]+\.[^\s@]{2,}$');

/// CC#35: vista previa del mensaje con el que se comparte la liga (identificador + texto + liga).
class _ShareMessage extends StatelessWidget {
  const _ShareMessage({required this.message, required this.phone, required this.subject});
  final String message, subject;
  final String? phone;

  @override
  Widget build(BuildContext context) {
    final c = context.c;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(borderRadius: BorderRadius.circular(10), border: Border.all(color: c.border)),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        const MutedText('MENSAJE PARA WHATSAPP (VISTA PREVIA)', size: 11),
        const SizedBox(height: 8),
        Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
          decoration: BoxDecoration(color: c.appBg, borderRadius: BorderRadius.circular(8)),
          child: SelectableText(message, style: TextStyle(fontSize: 13.5, color: c.fg)),
        ),
        const SizedBox(height: 10),
        Wrap(spacing: 8, runSpacing: 8, children: [
          Btn('Copiar mensaje', icon: Icons.copy, small: true, variant: BtnVariant.secondary, onPressed: () => copyText(context, message, 'Mensaje copiado con la liga.')),
          Btn('Abrir en WhatsApp', icon: Icons.chat_outlined, small: true, variant: BtnVariant.secondary, onPressed: () => openUrl(context, whatsappShareUrl(message, phone))),
          Btn('Compartir', icon: Icons.share_outlined, small: true, variant: BtnVariant.secondary, onPressed: () => SharePlus.instance.share(ShareParams(text: message, subject: subject))),
        ]),
      ]),
    );
  }
}

/// Antes de mandar la liga, el asesor elige qué documentos pide en la primera
/// entrega y cuáles puede subir el cliente después.
class _DocumentTimingCard extends StatefulWidget {
  const _DocumentTimingCard({required this.ctx});
  final ExpedienteCtx ctx;

  @override
  State<_DocumentTimingCard> createState() => _DocumentTimingCardState();
}

class _DocumentTimingCardState extends State<_DocumentTimingCard> {
  List<DocumentResponse>? documents;
  String? saving;

  @override
  void initState() {
    super.initState();
    api.listDocuments(widget.ctx.expediente.id).then((d) => mounted ? setState(() => documents = d) : null).catchError((Object err) {
      if (mounted) showToast(context, errorText(err));
      return null;
    });
  }

  Future<void> markNa(DocumentResponse d, String justification) async {
    setState(() => saving = d.id);
    try {
      final updated = await api.markNotApplicable(d.id, justification);
      if (mounted) {
        setState(() => documents = documents?.map((x) => x.id == updated.id ? updated : x).toList());
        showToast(context, '"${d.customName ?? documentTypeLabel(d.type)}" quedó como No aplica: ya no se le pedirá al cliente.');
      }
    } catch (err) {
      if (mounted) showToast(context, errorText(err));
    } finally {
      if (mounted) setState(() => saving = null);
    }
  }

  Future<void> applyAgain(DocumentResponse d) async {
    setState(() => saving = d.id);
    try {
      final updated = await api.requestAgain(d.id);
      if (mounted) {
        setState(() => documents = documents?.map((x) => x.id == updated.id ? updated : x).toList());
        showToast(context, 'El documento vuelve a pedirse; el cambio quedó en la bitácora.');
      }
    } catch (err) {
      if (mounted) showToast(context, errorText(err));
    } finally {
      if (mounted) setState(() => saving = null);
    }
  }

  Future<void> change(List<DocumentResponse> docs, bool deferred, [String? reason]) async {
    final targets = docs.where((d) => d.deferred != deferred).toList();
    if (targets.isEmpty) return;
    setState(() => saving = targets.length == 1 ? targets.first.id : 'all');
    try {
      final updated = await Future.wait(targets.map((d) => api.setDocumentDeferred(d.id, deferred, reason)));
      final byId = {for (final d in updated) d.id: d};
      if (mounted) setState(() => documents = documents?.map((d) => byId[d.id] ?? d).toList());
    } catch (err) {
      if (mounted) showToast(context, errorText(err));
    } finally {
      if (mounted) setState(() => saving = null);
    }
  }

  @override
  Widget build(BuildContext context) {
    final c = context.c;
    final docs = documents;
    if (docs == null) {
      return const AppCard(
        child: CardHeader(title: '¿Qué documentos pides primero?', description: 'Cargando requisitos…'),
      );
    }
    final open = docs.where((d) => d.required && d.status != 'ACCEPTED' && d.status != 'NOT_APPLICABLE').toList();
    // CC#46: los «No aplica» se muestran aparte con su motivo y se pueden corregir.
    final notApplicable = docs.where((d) => d.required && d.status == 'NOT_APPLICABLE').toList();
    if (open.isEmpty && notApplicable.isEmpty) return const SizedBox.shrink();
    final canNa = context.watch<AuthState>().can('DOCUMENT_MARK_NOT_APPLICABLE');
    final ctx = widget.ctx;
    final names = {for (final p in ctx.participants) p.id: p};
    final ordered = [...ctx.participants]..sort((a, b) => a.ordinal.compareTo(b.ordinal));
    final groups = [
      for (final p in ordered) (title: '${p.fullName} · ${label(participantRoleLabels, p.role)}', docs: open.where((d) => d.participantId == p.id).toList()),
      (
        title: ctx.expediente.personType == 'MORAL' ? 'Inmueble y empresa' : 'Inmueble',
        docs: open.where((d) => d.participantId == null || !names.containsKey(d.participantId)).toList(),
      ),
    ].where((g) => g.docs.isNotEmpty);
    final later = open.where((d) => d.deferred).length;
    return AppCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const CardHeader(
            title: '¿Qué documentos pides primero?',
            description:
                'Marca lo que necesitas en la primera entrega. Lo demás el cliente lo podrá subir después desde su misma liga, cuando lo tenga; se sigue necesitando para aprobar la documentación y generar el contrato.',
          ),
          Wrap(
            spacing: 12,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text.rich(
                TextSpan(
                  children: [
                    TextSpan(
                      text: '${open.length - later}',
                      style: TextStyle(fontWeight: FontWeight.w600, color: c.fg),
                    ),
                    const TextSpan(text: ' se piden ahora · '),
                    TextSpan(
                      text: '$later',
                      style: TextStyle(fontWeight: FontWeight.w600, color: c.fg),
                    ),
                    const TextSpan(text: ' para después'),
                  ],
                ),
                style: TextStyle(fontSize: 13.5, color: c.muted),
              ),
              if (later > 0) LinkText('Pedir todos ahora', onTap: saving != null ? () {} : () => change(open, false)),
            ],
          ),
          const SizedBox(height: 10),
          for (final g in groups) ...[
            Padding(
              padding: const EdgeInsets.only(top: 8, bottom: 6),
              child: Text(
                g.title,
                style: TextStyle(fontWeight: FontWeight.w600, color: c.fg, fontSize: 13.5),
              ),
            ),
            for (final d in g.docs)
              Padding(
                padding: const EdgeInsets.only(bottom: 6),
                child: Material(
                  color: !d.deferred ? Color.alphaBlend(Brand.gold.withValues(alpha: 0.05), c.card) : c.card,
                  clipBehavior: Clip.antiAlias,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(12),
                    side: BorderSide(color: !d.deferred ? Brand.gold.withValues(alpha: 0.6) : c.border),
                  ),
                  child: CheckboxListTile(
                    value: !d.deferred,
                    dense: true,
                    controlAffinity: ListTileControlAffinity.leading,
                    onChanged: saving != null
                        ? null
                        : (v) async {
                            if (v == true) {
                              change([d], false);
                            } else {
                              // CC#46: se pregunta si aplica (se entrega después) o no aplica (con motivo).
                              final answer = await askApplicability(
                                context,
                                documentName: d.customName ?? documentTypeLabel(d.type),
                                canMarkNotApplicable: canNa,
                                notApplicableBlockedReason: d.type == 'INE'
                                    ? 'La identificación no admite «No aplica»: si no tiene INE, se carga otra identificación oficial vigente.'
                                    : null,
                              );
                              if (answer == null) return;
                              if (answer.later) {
                                change([d], true, answer.text);
                              } else {
                                markNa(d, answer.text);
                              }
                            }
                          },
                    title: Text(d.customName ?? documentTypeLabel(d.type), style: TextStyle(fontSize: 13.5, color: c.fg)),
                    subtitle: d.deferred && d.deferralReason != null ? Text('Razón: ${d.deferralReason}', style: TextStyle(fontSize: 12, color: c.muted)) : null,
                    secondary: Text(
                      !d.deferred ? 'Ahora' : 'Después',
                      style: TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: !d.deferred ? c.goldText : c.muted),
                    ),
                  ),
                ),
              ),
          ],
          if (notApplicable.isNotEmpty) ...[
            const Divider(height: 24),
            Text('No aplican a este expediente', style: TextStyle(fontWeight: FontWeight.w600, color: c.fg, fontSize: 13.5)),
            const SizedBox(height: 6),
            for (final d in notApplicable)
              Padding(
                padding: const EdgeInsets.only(bottom: 6),
                child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  Expanded(
                    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                      Text(d.customName ?? documentTypeLabel(d.type), style: TextStyle(fontSize: 13.5, color: c.fg)),
                      MutedText('No aplica: ${d.notApplicableJustification ?? ''}', size: 12),
                    ]),
                  ),
                  if (canNa) Btn('Sí aplica', small: true, variant: BtnVariant.ghost, onPressed: saving != null ? null : () => applyAgain(d)),
                ]),
              ),
          ],
        ],
      ),
    );
  }
}

/// Control de Cambios #2: el aviso de privacidad no bloquea el alta; se ve si está pendiente o
/// firmado, se puede seguir sin él y cargar el aviso firmado en papel. (Imprimirlo: desde la web.)
class _PrivacyCard extends StatefulWidget {
  const _PrivacyCard({required this.ctx});
  final ExpedienteCtx ctx;

  @override
  State<_PrivacyCard> createState() => _PrivacyCardState();
}

class _PrivacyCardState extends State<_PrivacyCard> {
  Json? status;
  bool busy = false;
  /// CC#44: liga recién generada (solo se muestra una vez: el backend guarda únicamente su hash).
  ({String url, String expiresAt})? newLink;

  ExpedienteResponse get e => widget.ctx.expediente;

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    try {
      final s = await api.getPrivacyStatus(e.id);
      if (mounted) setState(() => status = s);
    } catch (_) {}
  }

  Future<void> act(Future<void> Function() action, String success) async {
    setState(() => busy = true);
    try {
      await action();
      if (mounted) showToast(context, success);
      await load();
      await widget.ctx.reload();
    } catch (err) {
      if (mounted) showToast(context, errorText(err));
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> uploadSigned() async {
    var secondary = true;
    final ok = await showAppSheet<bool>(
      context,
      title: 'Cargar aviso firmado en papel',
      builder: (ctx, setSheet) => Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        const MutedText('Sube el escaneo o la foto del aviso impreso con la firma del titular. Se guarda en los documentos del expediente.', size: 12),
        const SizedBox(height: 8),
        CheckboxListTile(
          contentPadding: EdgeInsets.zero,
          value: secondary,
          onChanged: (v) => setSheet(() => secondary = v ?? false),
          title: const Text('Aceptó las finalidades secundarias (no marcó la casilla para negarse).', style: TextStyle(fontSize: 13)),
        ),
      ]),
      footer: (ctx, _) => [
        Btn('Cancelar', variant: BtnVariant.ghost, onPressed: () => Navigator.pop(ctx, false)),
        Btn('Elegir archivo', icon: Icons.upload_outlined, onPressed: () => Navigator.pop(ctx, true)),
      ],
    );
    if (ok != true || !mounted) return;
    final files = await pickUploadFiles(context);
    if (files == null) return;
    await act(() => api.uploadPhysicalPrivacySignature(e.id, files, secondary),
        'Aviso cargado: está en Documentos como «Aviso de Privacidad». Revisa que esté firmado y acéptalo ahí.');
  }

  Future<void> issueLink() async {
    setState(() => busy = true);
    try {
      final issued = await api.issuePrivacySignLink(e.id);
      if (mounted) setState(() => newLink = (url: frontendLink(issued['url'] as String? ?? '', 'aviso'), expiresAt: issued['expiresAt'] as String? ?? ''));
      await load();
    } catch (err) {
      if (mounted) showToast(context, errorText(err));
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final auth = context.watch<AuthState>();
    final s = status;
    final signed = s?['status'] == 'SIGNED';
    // CC#45: un escaneo cargado no es firma confirmada hasta aceptarlo en Documentos.
    final verifying = s?['status'] == 'PENDING_VERIFICATION';
    final signedDigitally = signed && s?['signatureMethod'] == 'DIGITAL';
    final link = s?['signLink'] as Map<String, dynamic>?;
    final canEdit = auth.can('EXPEDIENT_EDIT') || auth.can('DOCUMENT_UPLOAD');
    final beforeDocuments = e.status == 'DRAFT' || e.status == 'WAITING_PRIVACY';
    final how = s?['signatureMethod'] == 'PHYSICAL'
        ? 'En papel, en la oficina'
        : s?['signatureChannel'] == 'SIGN_LINK'
            ? 'En la liga para firmar el aviso, con firma digital'
            : 'En su liga, con firma digital';
    final message = newLink == null
        ? ''
        : 'Hola, te compartimos la liga de CENTURY 21 Genera para leer y firmar tu Aviso de Privacidad.\n'
            'Solo sirve para firmar el aviso; no necesitas crear una cuenta. La liga es personal: no la compartas.\n\n${newLink!.url}';
    return AppCard(
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        const CardHeader(
          title: 'Aviso de privacidad',
          description: 'No detiene el alta: el titular puede firmarlo en una liga o en papel en la oficina. Se necesita firmado antes del contrato.',
        ),
        if (s == null)
          const MutedText('Cargando…', size: 12)
        else
          Wrap(spacing: 8, runSpacing: 4, crossAxisAlignment: WrapCrossAlignment.center, children: [
            AppBadge(signed ? 'Firmado' : verifying ? 'Firma por verificar' : 'Pendiente de firma', tone: signed ? Tone.success : Tone.warning),
            if (signed || verifying)
              MutedText(
                '$how · ${formatDateTime(s['signedAt'] as String?)}'
                '${s['secondaryPurposesAccepted'] == false ? ' · finalidades secundarias y promocionales: no autorizadas' : s['secondaryPurposesAccepted'] == true ? ' · finalidades secundarias y promocionales: autorizadas' : ''}',
                size: 12,
              ),
          ]),
        if (verifying) ...[
          const SizedBox(height: 8),
          const MutedText('Se cargó un archivo, pero cargarlo no confirma la firma. Ábrelo en Documentos («Aviso de Privacidad»), comprueba que esté firmado y acéptalo.', size: 11),
        ] else if (s?['signedDocumentId'] != null) ...[
          const SizedBox(height: 8),
          const MutedText('El aviso firmado está en la pestaña Documentos como «Aviso de Privacidad».', size: 11),
        ],
        if (canEdit) ...[
          const SizedBox(height: 12),
          Wrap(spacing: 6, runSpacing: 6, children: [
            if (beforeDocuments)
              Btn('Continuar sin firmar', icon: Icons.fast_forward_outlined, small: true, loading: busy, onPressed: () => act(() => api.deferPrivacySignature(e.id), 'El expediente sigue al paso de documentos. El aviso queda pendiente de firma.')),
            if (!signedDigitally)
              Btn(link?['usable'] == true ? 'Generar una liga nueva' : 'Generar liga para firmar aviso de privacidad',
                  icon: Icons.link, small: true, variant: beforeDocuments ? BtnVariant.secondary : BtnVariant.primary, onPressed: busy ? null : issueLink),
            Btn(signed || verifying ? 'Cargar otro aviso firmado' : 'Cargar aviso firmado', icon: Icons.upload_outlined, small: true, variant: BtnVariant.secondary, onPressed: busy ? null : uploadSigned),
          ]),
          if (newLink != null) ...[
            const SizedBox(height: 10),
            MutedText('Solo sirve para leer y firmar el aviso de este expediente. Vence el ${formatDateTime(newLink!.expiresAt)} y deja de funcionar al firmarse. El aviso sigue pendiente hasta que el cliente lo firme.', size: 11),
            const SizedBox(height: 8),
            _ShareMessage(message: message, phone: null, subject: 'Aviso de privacidad · CENTURY 21 Genera'),
          ] else if (link != null && !signedDigitally) ...[
            const SizedBox(height: 8),
            if (link['usedAt'] != null)
              MutedText('Liga para firmar el aviso usada el ${formatDateTime(link['usedAt'] as String?)}.', size: 11)
            else if (link['usable'] == true) ...[
              MutedText(
                  'Hay una liga para firmar el aviso activa (vence el ${formatDateTime(link['expiresAt'] as String?)}${link['lastOpenedAt'] != null ? '; el cliente la abrió el ${formatDateTime(link['lastOpenedAt'] as String?)}' : '; aún no se abre'}). Por seguridad no se vuelve a mostrar: genera una nueva para reenviarla.',
                  size: 11),
              Btn('Desactivar liga', icon: Icons.link_off, small: true, variant: BtnVariant.ghost, onPressed: busy ? null : () => act(() => api.revokePrivacySignLink(e.id), 'La liga para firmar el aviso quedó desactivada.')),
            ] else
              MutedText('La última liga para firmar el aviso ${link['revokedAt'] != null ? 'se desactivó' : 'venció'}. Genera una nueva si el cliente aún no lo firma.', size: 11),
          ],
          const SizedBox(height: 6),
          const MutedText('Para imprimirlo y firmarlo en la oficina, usa "Imprimir para firma" en la versión web.', size: 11),
        ],
      ]),
    );
  }
}


/// CC#54: propiedad del CRM y publicación de Century 21 vinculadas (en la app solo se consulta;
/// el vínculo se crea o cambia desde la web).
class _ListingLinkCard extends StatefulWidget {
  const _ListingLinkCard({required this.expedienteId});
  final String expedienteId;

  @override
  State<_ListingLinkCard> createState() => _ListingLinkCardState();
}

class _ListingLinkCardState extends State<_ListingLinkCard> {
  Json? view;
  String? error;

  @override
  void initState() {
    super.initState();
    api.getListingLink(widget.expedienteId).then((v) {
      if (mounted) setState(() => view = v);
    }).catchError((Object err) {
      if (mounted) setState(() => error = errorText(err));
    });
  }

  static const _captation = {'EXCLUSIVA': 'Exclusiva', 'OPCION': 'En opción'};

  @override
  Widget build(BuildContext context) {
    final c = context.c;
    final v = view;
    final property = v?['property'] is Map ? Json.from(v!['property'] as Map) : null;
    final differences = (v?['differences'] as List?)?.cast<String>() ?? const <String>[];
    final captation = v?['captationType'] as String?;
    final status = v?['captationStatus'] as String?;
    return AppCard(
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        const CardHeader(
          title: 'Propiedad del CRM y publicación en Century 21',
          description: 'Si la publicación está en exclusiva o en opción. El vínculo se crea o cambia desde la web.',
        ),
        if (error != null) Text(error!, style: TextStyle(color: c.dangerText)),
        if (v == null && error == null) const MutedText('Cargando…'),
        if (v != null && v['linked'] != true)
          const AppBadge('Pendiente de vinculación', tone: Tone.warning),
        if (v != null && v['linked'] == true && property != null) ...[
          Text('${property['headline'] ?? ''}', style: TextStyle(fontWeight: FontWeight.w600, color: c.fg)),
          MutedText(
            [property['propertyTypeLabel'], property['location'], property['online21Id'] != null ? 'ID 21Online ${property['online21Id']}' : null]
                .where((x) => x != null && '$x'.isNotEmpty)
                .join(' · '),
            size: 12.5,
          ),
          const SizedBox(height: 8),
          Wrap(spacing: 8, runSpacing: 6, crossAxisAlignment: WrapCrossAlignment.center, children: [
            Text('Tipo de captación:', style: TextStyle(fontWeight: FontWeight.w500, color: c.fg)),
            captation != null
                ? AppBadge(_captation[captation] ?? captation, tone: captation == 'EXCLUSIVA' ? Tone.success : Tone.info)
                : const AppBadge('Pendiente de verificar', tone: Tone.warning),
            MutedText(
              status == 'PUBLICATION'
                  ? 'Según la publicación.'
                  : status == 'VERIFIED'
                  ? 'Verificado a mano por ${v['verifiedByName'] ?? '—'}.'
                  : 'No se ha comprobado.',
              size: 12,
            ),
          ]),
          if (differences.isNotEmpty) ...[
            const SizedBox(height: 8),
            for (final d in differences) Text('• $d', style: TextStyle(fontSize: 12, color: c.warningText)),
          ],
          const SizedBox(height: 6),
          MutedText('Vinculado por ${v['linkedByName'] ?? '—'} el ${formatDateTime(v['linkedAt'] as String?)}.', size: 12),
        ],
      ]),
    );
  }
}
