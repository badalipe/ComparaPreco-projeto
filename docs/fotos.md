# fotos.json — fotos verificadas por EAN

Lista pronta de fotos de produtos, publicada na raiz do repo e baixada
pelo app ao abrir (última cópia boa fica guardada no aparelho).

Formato:

```json
{
  "atualizadoEm": "2026-12-16T22:56:53-03:00",
  "fotos": { "7892840820404": "https://images.openfoodfacts.org/..." }
}
```

- Chave: EAN (8/12/13 dígitos). Valor: URL pública da foto frontal.
- No app é o penúltimo recurso de foto: depois de foto aprendida,
  Open Food Facts, Open Products Facts e BeepScan ao vivo; antes da
  foto ilustrativa de hortifruti. Não é aprendida no aparelho — se a
  lista mudar, a foto muda junto.
- Quem gera: auditoria periódica fora do app confere os EANs do
  catálogo embutido no OFF/OPF em lotes com pausa (respeitando rate
  limit) e republica este arquivo. Atualizar a lista não exige APK novo.
