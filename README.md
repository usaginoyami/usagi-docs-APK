# Usagi Docs 🐰

Visualizador de documentos da suíte UsagiNoYami. Kotlin + Jetpack Compose, tema vermelho e preto.

## Versão 0.1
Abre (somente leitura):
- **PDF** (leitor do próprio Android): rolagem vertical, zoom com pinça (ou − / +) com rolagem lateral, modo noturno, **ir para a página** (toque em "N / M"), **lembra a página** onde você parou e **busca de texto** (lista as ocorrências página a página)
- **DOCX, ODT, EPUB**: texto (títulos, listas, tabelas simples) **e imagens** no lugar onde aparecem. **DOC (Word 97-2003), RTF**: só texto
- **XLSX, ODS, CSV, TSV**: **tabela** com abas, rolagem nos dois sentidos, busca nas células, toque na célula para copiar (até 5000 linhas e 80 colunas por aba)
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
- **Prateleira**: abas Recentes, Tudo, PDF, Textos, Planilhas e Livros com os documentos do celular (PDF, DOCX, DOC, ODT, RTF, TXT, MD, XLSX, ODS, CSV, EPUB), do mais novo para o mais velho. Pede acesso a **todos os arquivos** uma vez (opcional; sem ele o app funciona como antes). Não varre `Android/`, pastas ocultas e cache
- Sem internet

## Como abrir
Android Studio → **Open** → pasta `usagi-docs` → rodar no celular (Android 8 ou mais novo).

## Estrutura
- `DocParsers.kt` — tipos, decodificação de texto, DOCX/ODT/RTF/HTML e leitor de .doc (OLE) — Kotlin puro, testado com arquivos reais
- `Recents.kt` — lista de recentes
- `Shelf.kt` — varre o armazenamento e separa por tipo (Kotlin puro, testado)
- `DocsViewModel.kt` — abre e lê o arquivo
- `DocsScreens.kt`, `TextReader.kt`, `PdfReader.kt` — telas
- `MainActivity.kt` — seletor e "Abrir com"
- `core-theme/` — tema compartilhado (cópia)

## Limites conhecidos
- PDF com senha ainda não abre
- Busca no PDF: só acha PDFs com texto (escaneados não têm), vai até a página mas não destaca a palavra; fontes Type3 podem perder ligaduras
- Planilha .xls antiga não abre (salve como .xlsx); fórmulas aparecem com o último valor calculado
- .doc muito antigo (Word 6/95) e .doc com senha não abrem
- Em .doc os títulos e marcadores de lista não aparecem (o formato não guarda isso junto do texto)
- Não edita documentos

## Próximas versões
- [ ] PPTX
- [ ] Destacar a palavra buscada dentro da página do PDF
