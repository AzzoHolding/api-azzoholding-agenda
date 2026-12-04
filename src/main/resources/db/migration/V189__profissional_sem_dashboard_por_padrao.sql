-- LE-029 (testes E2E): o papel global PROFESSIONAL trazia `dashboard:view` desde a V17, e os endpoints
-- /api/v1/dashboard/** entregavam o faturamento do salao inteiro a qualquer profissional sem perfil de acesso.
-- Quem decide quem ve o dashboard e o dono, pelo perfil de acesso (rota /dashboard -> dashboard:view, V125):
-- profissional COM perfil nao e afetada (o acesso dela vem do perfil, nao deste papel).
-- Aqui so sai a permissao padrao do papel global; nada e bloqueado por papel no codigo.
DELETE FROM role_permissions
WHERE role_id IN (SELECT id FROM roles WHERE name = 'PROFESSIONAL')
  AND permission_id IN (SELECT id FROM permissions WHERE code = 'dashboard:view');
