package com.quickprice.app

/**
 * Otimização de URL de imagem de produto.
 *
 * Problema: a OpenFoodFacts serve a foto original da Europa, muitas vezes
 * em .400.jpg / .full (1500px+). Na lista isso era lento no Brasil.
 *
 * Solução (sem custo, sem cadastro):
 *  1. Troca .400.jpg -> .200.jpg (8 KB em vez de 26 KB, ~4x mais rápido).
 *  2. Passa a URL pelo wsrv.nl (images.weserv.nl), proxy gratuito via
 *     Cloudflare: redimensiona para a largura pedida, converte para
 *     WebP e cacheia 7-31 dias no edge. Ex.:
 *     https://wsrv.nl/?url=images.openfoodfacts.org/.../front_en.879.400.jpg&w=300&output=webp&q=70&maxage=1y
 *
 * O Coil já cacheia em disco (250 MB, ver ComparaPrecoApp), então a
 * 2ª vez a mesma imagem nem sai do celular.
 *
 * Limite do wsrv.nl: 2.500 imagens não-cacheadas/IP/10 min (best-effort,
 * sem SLA). Por isso a URL resolvida deve ser guardada em cache
 * (eanCache / cacheImg) e nunca recalculada a cada scroll.
 */
object ImageUrl {

    /** Largura ideal para a thumb da lista (ImageView de 52dp). */
    const val LARGURA_LISTA = 200

    /** Largura ideal para a foto grande da MainActivity. */
    const val LARGURA_DETALHE = 600

    /** Troca .400.jpg (lenta) pela .200.jpg (rápida). Também cobre .full. */
    fun versaoRapida(url: String): String =
        url.replace(".400.jpg", ".200.jpg")
            .replace(".400.png", ".200.png")
            .replace(".400.jpeg", ".200.jpeg")
            .replace(".full.jpg", ".200.jpg")
            .replace(".full.png", ".200.png")
            .replace(".full.jpeg", ".200.jpeg")

    /**
     * Devolve a URL otimizada via wsrv.nl, ou null se a URL for inválida.
     * Se já for uma URL wsrv.nl, devolve como está (não embrulha 2x).
     *
     * Formato testado ao vivo (04/12/2026): a URL da OFF em .400.jpg
     * (33.108 bytes, 1,29s) virou WebP de 7.954 bytes em 1,23s com
     * `?url=images.openfoodfacts.org/images/...` — sem esquema e sem
     * codificar as barras. A variante com a URL completa codificada
     * (`url=https%3A%2F%2F...`) demorou 9,94s para o mesmo arquivo,
     * por isso NÃO codificamos a URL inteira aqui.
     */
    fun otimizar(url: String?, largura: Int = LARGURA_LISTA): String? {
        val limpa = url?.trim().orEmpty()
        if (limpa.isEmpty()) return null
        if (limpa.startsWith("https://wsrv.nl/", ignoreCase = true) ||
            limpa.startsWith("http://wsrv.nl/", ignoreCase = true)
        ) return limpa
        if (!limpa.startsWith("http://") && !limpa.startsWith("https://")) return null
        val rapida = versaoRapida(limpa)
        // wsrv.nl espera host+caminho, sem esquema e sem codificar as barras.
        // Só a query (se houver) é codificada, para não quebrar os parâmetros.
        val semEsquema = rapida.removePrefix("https://").removePrefix("http://")
        val semQuery = semEsquema.substringBefore("?")
        val query = semEsquema.substringAfter("?", "")
        val alvo = if (query.isEmpty()) semQuery else {
            val codificada = try {
                java.net.URLEncoder.encode(query, "UTF-8")
            } catch (_: Exception) {
                query
            }
            "$semQuery?$codificada"
        }
        return "https://wsrv.nl/?url=$alvo&w=$largura&output=webp&q=70&maxage=1y"
    }
}
