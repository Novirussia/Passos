package br.passos

/** Orientacao de segundo plano para a marca do celular. Os nomes dos menus mudam com a versao. */
fun backgroundTip(manufacturer: String, brand: String): String {
    val m = "$manufacturer $brand".lowercase()
    fun has(vararg names: String) = names.any { it in m }
    return when {
        has("xiaomi", "redmi", "poco") ->
            "Nos ajustes do app, ligue \"Início automático\" e, em Economia de bateria, escolha \"Sem restrições\"."
        has("samsung") ->
            "Abra Configurações > Bateria > Limites de uso em segundo plano e coloque o Passos na lista dos que nunca são suspensos."
        has("huawei", "honor") ->
            "Abra Configurações > Bateria > Inicialização de apps, passe o Passos para manual e ligue as opções de início automático e de executar em segundo plano."
        has("oppo", "realme", "oneplus") ->
            "Nos ajustes do app, em Uso da bateria, permita atividade em segundo plano e início automático."
        has("vivo", "iqoo") ->
            "Nos ajustes do app, permita \"Início automático\" e alto consumo de bateria em segundo plano."
        else ->
            "Nos ajustes do app, em Bateria, escolha \"Sem restrições\" ou \"Não otimizar\"."
    }
}
