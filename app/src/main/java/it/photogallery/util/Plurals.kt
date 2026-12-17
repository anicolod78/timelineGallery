package it.photogallery.util

/** Accordo singolare/plurale: evita gli "1 elementi" sparsi per l'interfaccia. */
object Plurals {
    fun elementi(n: Int) = if (n == 1) "1 elemento" else "$n elementi"
    fun selezionati(n: Int) = if (n == 1) "1 selezionato" else "$n selezionati"
    fun cartelle(n: Int) = if (n == 1) "1 cartella" else "$n cartelle"
    fun file(n: Int) = if (n == 1) "1 file" else "$n file"

    /** Es. fileAgg(1, "spostato", "spostati") -> "1 file spostato". */
    fun fileAgg(n: Int, singolare: String, plurale: String) =
        if (n == 1) "1 file $singolare" else "$n file $plurale"
}
