package com.quickprice.app

import java.text.Normalizer

/**
 * Foto ilustrativa de hortifruti (v2.45, ampliado na v2.46; pedido do Felipe 16/12/2026):
 * fruta/legume por kg (PLU, sem EAN) não tem foto nas fontes por código
 * de barras e ficava no placeholder. Aqui entra uma foto genérica do
 * Wikimedia Commons (licenças em docs/creditos-fotos.md), SÓ como
 * último recurso: foto aprendida/OFF/OPF/BeepScan/EAN do catálogo têm
 * prioridade, a genérica não é aprendida nem memorizada como falha, e
 * foto real futura ganha dela. Na tela leva a legenda "foto ilustrativa".
 */
object FotoHortifruti {

    private val FOTOS = mapOf(
        "uva" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/53/Grapes%2C_Rostov-on-Don%2C_Russia.jpg/500px-Grapes%2C_Rostov-on-Don%2C_Russia.jpg",
        "tomate" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/89/Tomato_je.jpg/500px-Tomato_je.jpg",
        "cebola" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a2/Mixed_onions.jpg/500px-Mixed_onions.jpg",
        "banana" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/de/Bananavarieties.jpg/500px-Bananavarieties.jpg",
        "maca" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/15/Red_Apple.jpg/500px-Red_Apple.jpg",
        "melao" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e7/Cantaloupe_and_canary_melon.jpg/500px-Cantaloupe_and_canary_melon.jpg",
        "batata" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/ab/Patates.jpg/500px-Patates.jpg",
        "cenoura" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a2/Vegetable-Carrot-Bundle-wStalks.jpg/500px-Vegetable-Carrot-Bundle-wStalks.jpg",
        "alface" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/da/Iceberg_lettuce_in_SB.jpg/500px-Iceberg_lettuce_in_SB.jpg",
        "laranja" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e3/Oranges_-_whole-halved-segment.jpg/500px-Oranges_-_whole-halved-segment.jpg",
        "limao" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e4/P1030323.JPG/500px-P1030323.JPG",
        "mamao" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/ee/Papaya_-_longitudinal_section_close-up_view.jpg/500px-Papaya_-_longitudinal_section_close-up_view.jpg",
        "abacaxi" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/7/74/%E0%B4%95%E0%B5%88%E0%B4%A4%E0%B4%9A%E0%B5%8D%E0%B4%9A%E0%B4%95%E0%B5%8D%E0%B4%95.jpg/500px-%E0%B4%95%E0%B5%88%E0%B4%A4%E0%B4%9A%E0%B5%8D%E0%B4%9A%E0%B4%95%E0%B5%8D%E0%B4%95.jpg",
        "morango" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/4c/Garden_strawberry_%28Fragaria_%C3%97_ananassa%29_single2.jpg/500px-Garden_strawberry_%28Fragaria_%C3%97_ananassa%29_single2.jpg",
        "alho" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/9a/Garlic_bulbs_and_cloves.jpg/500px-Garlic_bulbs_and_cloves.jpg",
        "pimentao" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/85/Green-Yellow-Red-Pepper-2009.jpg/500px-Green-Yellow-Red-Pepper-2009.jpg",
        "abobrinha" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/92/CSA-Striped-Zucchini.jpg/500px-CSA-Striped-Zucchini.jpg",
        "chuchu" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/c/c2/Chayote_1.jpg/500px-Chayote_1.jpg",
        "xuxu" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/c/c2/Chayote_1.jpg/500px-Chayote_1.jpg",
        "beterraba" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/ae/Detroitdarkredbeets.png/250px-Detroitdarkredbeets.png",
        "repolho" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/7/71/Starr_080103-1276_Brassica_oleracea_var._capitata.jpg/500px-Starr_080103-1276_Brassica_oleracea_var._capitata.jpg",
        "coentro" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/40/Koriander_%28Coriandrum_sativum%29_Frische_B%C3%BCndel%2C_beim_T%C3%BCrken_in_MA--Josef_Schlaghecken.jpg/500px-Koriander_%28Coriandrum_sativum%29_Frische_B%C3%BCndel%2C_beim_T%C3%BCrken_in_MA--Josef_Schlaghecken.jpg",
        "salsa" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/97/Parsley.jpg/500px-Parsley.jpg",
        "cebolinha" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/bc/Spring_onions.jpg/500px-Spring_onions.jpg",
        "couve" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e9/Collard-Greens-Bundle.jpg/500px-Collard-Greens-Bundle.jpg",
        "rucula" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/be/Arugula.jpg/500px-Arugula.jpg",
        "agriao" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/84/Starr-180909-0775-Nasturtium_officinale-leaves-Lower_Kula_Pipeline_Waikamoi-Maui_%2845815387931%29.jpg/500px-Starr-180909-0775-Nasturtium_officinale-leaves-Lower_Kula_Pipeline_Waikamoi-Maui_%2845815387931%29.jpg",
        "espinafre" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/56/Fresh_Spinach_leaves.jpg/500px-Fresh_Spinach_leaves.jpg",
        "brocoli" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/41/Broccoli.jpg/500px-Broccoli.jpg",
        "vagem" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d6/Cut_Green_Beans.jpg/500px-Cut_Green_Beans.jpg",
        "quiabo" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/32/Bucket_of_raw_okra_pods.jpg/500px-Bucket_of_raw_okra_pods.jpg",
        "jilo" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d0/Fruta_Jil%C3%B3.JPG/500px-Fruta_Jil%C3%B3.JPG",
        "berinjela" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/fb/Aubergine.jpg/500px-Aubergine.jpg",
        "beringela" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/fb/Aubergine.jpg/500px-Aubergine.jpg",
        "pepino" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/96/ARS_cucumber.jpg/500px-ARS_cucumber.jpg",
        "abobora" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/f7/Pumpkin.jpg/500px-Pumpkin.jpg",
        "mandioca" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/2/2d/PeeLawPeeNam_Cassava_root_Yuca_Manioc.jpg/500px-PeeLawPeeNam_Cassava_root_Yuca_Manioc.jpg",
        "aipim" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/2/2d/PeeLawPeeNam_Cassava_root_Yuca_Manioc.jpg/500px-PeeLawPeeNam_Cassava_root_Yuca_Manioc.jpg",
        "macaxeira" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/2/2d/PeeLawPeeNam_Cassava_root_Yuca_Manioc.jpg/500px-PeeLawPeeNam_Cassava_root_Yuca_Manioc.jpg",
        "inhame" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/eb/YamsatBrixtonMarket.jpg/500px-YamsatBrixtonMarket.jpg",
        "gengibre" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/bb/Fresh_ginger_%2820240131%29.jpg/500px-Fresh_ginger_%2820240131%29.jpg",
        "pimenta" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e8/Peppers_dsc07818.jpg/500px-Peppers_dsc07818.jpg",
        "ervilha" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/11/Peas_in_pods_-_Studio.jpg/500px-Peas_in_pods_-_Studio.jpg",
        "acelga" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/be/Swiss_Chard.jpg/500px-Swiss_Chard.jpg",
        "melancia" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/7/7b/Summer_99.jpg/500px-Summer_99.jpg",
        "abacate" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/c/c9/Avocado_Hass_-_single_and_halved.jpg/500px-Avocado_Hass_-_single_and_halved.jpg",
        "manga" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/40/Mango_4.jpg/500px-Mango_4.jpg",
        "pera" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/c/cf/Pears.jpg/500px-Pears.jpg",
        "pessego" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d5/Peaches.jpg/500px-Peaches.jpg",
        "ameixa" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/6c/Plums.jpg/500px-Plums.jpg",
        "kiwi" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/b8/Kiwi_%28Actinidia_chinensis%29_1_Luc_Viatour.jpg/500px-Kiwi_%28Actinidia_chinensis%29_1_Luc_Viatour.jpg",
        "maracuja" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/11/Maracuj%C3%A1_em_fundo_preto.JPG/500px-Maracuj%C3%A1_em_fundo_preto.JPG",
        "goiaba" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/84/Goiaba_vermelha.jpg/500px-Goiaba_vermelha.jpg",
        "caqui" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/11/Persimmon-oliv1.jpg/500px-Persimmon-oliv1.jpg",
        "figo" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/32/Fresh_figs.jpg/500px-Fresh_figs.jpg",
        "coco" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/2/26/Coconut.jpg/500px-Coconut.jpg",
        // Grafia junta/sem hífen que aparece em cadastro
        "couveflor" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/0/08/Bloemkool.jpg/500px-Bloemkool.jpg",
        "alhoporo" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/43/Leek.jpg/500px-Leek.jpg",
        "batatadoce" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/94/Batata_doce.jpg/500px-Batata_doce.jpg",
        "cheiroverde" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/80/Curly_parsley.jpg/500px-Curly_parsley.jpg",
        "milhoverde" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d3/Corn_on_the_cob.jpg/500px-Corn_on_the_cob.jpg"
    )

    // Produto processado não ganha foto do hortifruti fresco: molho de
    // tomate com foto de tomate, uva passa com foto de uva etc. seria
    // foto errada. Token igual, igual ao casamento da foto.
    private val EXCLUSOES = setOf(
        "molho", "extrato", "conserva", "lata", "suco", "polpa", "passa",
        "desidratado", "desidratada", "frito", "frita", "palha", "chips",
        "farinha", "doce", "geleia", "vinagre", "tempero", "po", "flocos",
        "congelado", "congelada", "cristalizado", "cristalizada",
        "fuba", "canica", "pipoca", "ralado", "ralada", "leite",
        // Sabor de processado não é o hortifruti: iogurte de morango
        // ganhava foto de morango (print 18/12, Iogurte Nestlé Gar
        // 1,250g Morango). Categorias em que a fruta é só o sabor:
        "iogurte", "bebida", "lacteo", "lactea", "fermentado", "sorvete",
        "bala", "chiclete", "shampoo", "sabonete", "detergente",
        "amaciante", "perfume", "creme", "achocolatado", "cereal",
        "biscoito", "bolacha", "bolo", "torta", "pudim", "mousse",
        "vitamina", "shake", "whey", "nectar", "refresco", "essencia",
        "aroma", "sabor", "xarope", "cha"
    )

    // Qualificador que pode vir antes do item ("mini cenoura",
    // "baby alface") sem o produto deixar de ser o hortifruti.
    private val QUALIFICADORES_ANTES = setOf("mini", "baby", "organico", "organica")

    // Frases casam ANTES das exclusões e do token solto: "batata doce"
    // tem foto própria (não a da batata, e "doce" é exclusão), "couve
    // flor" não é couve, "alho poró" não é alho, "coco verde" não é o
    // coco seco, "milho verde" é a espiga (milho seco/fubá/pipoca não
    // ganha foto), "cheiro verde" é o maço de tempero.
    private val FOTOS_FRASE = listOf(
        listOf("cheiro", "verde") to "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/80/Curly_parsley.jpg/500px-Curly_parsley.jpg",
        listOf("couve", "flor") to "https://thumb.wikimedia.org/wikipedia/commons/thumb/0/08/Bloemkool.jpg/500px-Bloemkool.jpg",
        listOf("milho", "verde") to "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d3/Corn_on_the_cob.jpg/500px-Corn_on_the_cob.jpg",
        listOf("alho", "poro") to "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/43/Leek.jpg/500px-Leek.jpg",
        listOf("batata", "doce") to "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/94/Batata_doce.jpg/500px-Batata_doce.jpg",
        listOf("coco", "verde") to "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/35/Coco_verde.jpg/500px-Coco_verde.jpg",
        listOf("coco", "seco") to "https://thumb.wikimedia.org/wikipedia/commons/thumb/2/26/Coconut.jpg/500px-Coconut.jpg"
    )

    // Combinações em que a foto genérica seria de outro produto:
    // pimenta-do-reino é tempero seco, não a pimenta fresca.
    private val EXCLUSOES_FRASE = listOf(
        listOf("pimenta", "do", "reino"),
        listOf("pimenta", "reino")
    )

    /** URL ilustrativa para a descrição, ou null. Casamento por token
     *  igual (nunca substring: "uva" não casa dentro de outra palavra). */
    fun urlPara(descricao: String, largura: Int = ImageUrl.LARGURA_DETALHE): String? {
        val tokens = tokens(descricao)
        if (tokens.isEmpty()) return null
        // O hortifruti é o produto, não o sabor: a palavra/frase da
        // foto tem que abrir a descrição (ou vir logo depois de um
        // qualificador como "mini"). "Morango Kg" ganha foto;
        // "Iogurte Nestlé Morango" e "Bolo de Cenoura" não.
        val inicio = if (tokens.first() in QUALIFICADORES_ANTES) 1 else 0
        for ((frase, url) in FOTOS_FRASE) {
            if (tokens.drop(inicio).take(frase.size) == frase) {
                return ImageUrl.otimizar(url, largura)
            }
        }
        if (tokens.any { it in EXCLUSOES }) return null
        for (frase in EXCLUSOES_FRASE) {
            if (tokens.windowed(frase.size).any { it == frase }) return null
        }
        val palavra = tokens.getOrNull(inicio)?.takeIf { it in FOTOS } ?: return null
        return ImageUrl.otimizar(FOTOS[palavra], largura)
    }

    /** Minúsculas, sem acento, singularizando o plural em "s"
     *  ("uvas"→"uva", "tomates"→"tomate", "melões"→"melao"). */
    private fun tokens(descricao: String): List<String> {
        val semAcento = Normalizer.normalize(descricao, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        return semAcento.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .map { singular(it) }
    }

    private fun singular(token: String): String = when {
        token.endsWith("oes") && token.length > 4 -> token.dropLast(3) + "ao"
        token.endsWith("s") && token.length > 3 -> token.dropLast(1)
        else -> token
    }
}
