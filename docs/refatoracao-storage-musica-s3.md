# Refatoração: upload de músicas para bucket S3

## Objetivo

Mover o upload de arquivos de áudio do catálogo de músicas para um bucket Amazon S3, mantendo o upload de imagens no Supabase Storage.

## Escopo da mudança

- `uploadImage` continua no Supabase.
- `uploadAudio` passa a gravar no S3.
- A API continua retornando uma URL pública do arquivo enviado.

## Mudanças técnicas aplicadas

### Backend

- Classe alterada:  
  `/home/runner/work/Deefy/Deefy/backend/src/main/java/br/com/deefy/service/impl/SupabaseCatalogStorageService.java`
  - `uploadAudio` agora usa `S3Client.putObject`.
  - validação de bucket S3 específico para áudio.
  - geração de URL pública:
    - usa `MUSIC_S3_PUBLIC_BASE_URL` quando informado;
    - fallback para `https://{bucket}.s3.{region}.amazonaws.com/{key}`.

- Dependência adicionada:
  - `software.amazon.awssdk:s3:2.30.36`
  - arquivo: `/home/runner/work/Deefy/Deefy/backend/pom.xml`

### Configuração

Novas variáveis:

- `AWS_REGION`
- `AWS_ACCESS_KEY_ID`
- `AWS_SECRET_ACCESS_KEY`
- `MUSIC_S3_BUCKET`
- `MUSIC_S3_PUBLIC_BASE_URL` (opcional)

Arquivos atualizados:

- `/home/runner/work/Deefy/Deefy/backend/src/main/resources/application.properties`
- `/home/runner/work/Deefy/Deefy/.env.example`
- `/home/runner/work/Deefy/Deefy/.env.production.example`
- `/home/runner/work/Deefy/Deefy/docker-compose.local.yml`
- `/home/runner/work/Deefy/Deefy/docker-compose.prod.yml`

### Documentação de API

- Ajuste de descrição do endpoint de upload de áudio para S3:  
  `/home/runner/work/Deefy/Deefy/backend/src/main/java/br/com/deefy/controller/docs/StorageControllerDocs.java`

## Plano de migração recomendado

1. Criar bucket S3 para músicas e política de acesso conforme necessidade (público ou via CDN/presigned URL).
2. Configurar variáveis de ambiente do backend.
3. Publicar versão com a refatoração.
4. Validar upload de áudio no painel admin e reprodução da URL retornada.
5. (Opcional) migrar arquivos antigos do Supabase para S3.

## Riscos e mitigação

- **Credenciais AWS ausentes/incorretas**: upload falhará com erro de storage.
  - Mitigação: validar `AWS_REGION` e credenciais no ambiente antes do deploy.
- **Bucket sem permissão de escrita**: `putObject` falha.
  - Mitigação: conferir política IAM/bucket (`s3:PutObject`).
- **URL pública inválida**: player não reproduz.
  - Mitigação: definir `MUSIC_S3_PUBLIC_BASE_URL` para domínio final (S3 direto ou CDN).
