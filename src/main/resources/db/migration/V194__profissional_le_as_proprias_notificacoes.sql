-- O papel PROFESSIONAL e criado pela API no primeiro cadastro de profissional, depois da V1 e da V17, e por
-- isso nunca recebeu o `notification:read` que elas dao. Profissional sem perfil de acesso levava 403 no
-- sino e em /notificacoes. A API ja restringe a leitura ao que e da propria profissional.
-- Quem tem perfil de acesso nao muda: ali a permissao ja vem para todos (PERMISSOES_PESSOAIS).
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'notification:read'
WHERE r.name = 'PROFESSIONAL'
ON CONFLICT (role_id, permission_id) DO NOTHING;
