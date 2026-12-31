# OP Mod — compilar pelo GitHub (sem instalar nada no seu PC)

Esta pasta tem **duas versões** do mod, prontas para compilar pelo GitHub Actions — os servidores do
GitHub baixam o Minecraft e o Fabric sem problema (diferente da sua internet/máquina, onde você
precisaria instalar Java e Gradle na mão).

```
opmod-repo/
├── .github/workflows/build.yml   ← a "receita" que compila as duas versões sozinha
├── 1.20.1/                       ← OP Mod 2.0.0, para Minecraft 1.20.1
└── 1.21.11/                      ← OP Mod 3.0.0, para Minecraft 1.21.11 (mais recente com Fabric)
```

## Passo a passo (uns 2 minutos de trabalho seu + 5 minutos de espera)

1. Entre em **https://github.com** e crie uma conta, se ainda não tiver.
2. Clique em **New** (ou no `+` no canto superior direito → **New repository**).
3. Dê um nome, por exemplo `opmod`, deixe como **Private** se quiser, e clique em **Create repository**.
4. Na página do repositório recém-criado, clique no link **"uploading an existing file"**
   (aparece na tela inicial, antes de qualquer commit).
5. **Arraste a pasta inteira `opmod-repo`** (com tudo dentro: `.github`, `1.20.1`, `1.21.11`) para a
   área de upload do GitHub. Espere carregar.
6. Role para baixo e clique em **Commit changes**.
7. Clique na aba **Actions**, no topo da página do repositório. Um workflow chamado
   **"Compilar OP Mod"** já deve aparecer rodando (ou "queued"). Se não aparecer, clique em
   **"I understand my workflows, go ahead and enable them"**.
8. Espere uns 5 a 10 minutos. Quando os dois quadradinhos ficarem verdes (✅), clique na execução
   mais recente.
9. Role até **Artifacts**, no final da página. Vai ter dois arquivos para baixar:
   - **opmod-1.20.1** → dentro tem o `opmod-2.0.0.jar`
   - **opmod-1.21.11** → dentro tem o `opmod-3.0.0.jar`
10. Baixe o `.zip` do artefato que você quer, extraia, e pegue o `.jar` de dentro.

## Se algum dos dois der ❌ (vermelho)

Clique na execução → clique no job que falhou (ex: "Compilar 1.20.1") → clique no passo
**"Rodar build"** para ver a mensagem de erro. Me manda o texto do erro (ou um print) que eu ajusto
o código e você sobe de novo (passo 5, arrastando os arquivos atualizados — o GitHub substitui
sozinho).

## Depois de ter o `.jar`

Veja o `LEIA-ME.md` que já te mandei antes para instalar: copie o `.jar` para
`%appdata%\.minecraft\mods`, junto com a Fabric API da versão certa, e use o perfil Fabric
correspondente no launcher.
