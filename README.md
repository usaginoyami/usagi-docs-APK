# Usagi Docs 🐰

Visualizador de documentos da suíte UsagiNoYami. Kotlin + Jetpack Compose, tema vermelho e preto.

## Versão 0.1
Abre (somente leitura):
- **PDF** (leitor do próprio Android): rolagem vertical, zoom em passos (− / +) com rolagem lateral, modo noturno (cores invertidas), indicador de página
- **DOCX, DOC (Word 97-2003), ODT, RTF**: mostra o **texto** (títulos, listas e tabelas simples); imagens e formatação fina não aparecem
- **TXT, MD, CSV, JSON, XML, LOG, SRT, código…**: UTF-8, UTF-16 ou Windows-1252 (detecta sozinho); arquivos de código/CSV/JSON em fonte monoespaçada
- **HTML**: texto sem as tags
- Arquivos grandes: texto até 10 MB (mostra só o começo, com aviso), documentos até 40 MB

Leitor de texto:
- 🔍 **busca** que ignora acento e maiúscula, com contador e ▲ ▼
- **A− / A+** muda o tamanho da letra
- ☀ / 🌙 modo **papel** (fundo creme) ou escuro
- Segure e arraste no texto para selecionar e copiar

Início:
- **ABRIR ARQUIVO** (seletor do Android) e lista de **recentes**
- **"Abrir com Usagi Docs"** funciona a partir de outros apps (gerenciador de arquivos, WhatsApp, e-mail…)
- Sem nenhuma permissão e sem internet

## Como abrir
Android Studio → **Open** → pasta `usagi-docs` → rodar no celular (Android 8 ou mais novo).

## Estrutura
- `DocParsers.kt` — tipos, decodificação de texto, DOCX/ODT/RTF/HTML e leitor de .doc (OLE) — Kotlin puro, testado com arquivos reais
- `Recents.kt` — lista de recentes
- `DocsViewModel.kt` — abre e lê o arquivo
- `DocsScreens.kt`, `TextReader.kt`, `PdfReader.kt` — telas
- `MainActivity.kt` — seletor e "Abrir com"
- `core-theme/` — tema compartilhado (cópia)

## Limites conhecidos
- PDF com senha ainda não abre
- .doc muito antigo (Word 6/95) e .doc com senha não abrem
- Em .doc os títulos e marcadores de lista não aparecem (o formato não guarda isso junto do texto)
- Não edita documentos

## Próximas versões
- [ ] Ir para a página (PDF) e lembrar onde parou
- [ ] Zoom com pinça no PDF
- [ ] Buscar texto dentro do PDF
- [ ] Mostrar imagens de DOCX/ODT
- [ ] XLSX / CSV em tabela, PPTX
- [ ] EPUB
