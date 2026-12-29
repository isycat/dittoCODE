package dittocode.api

/** Egu ovomo's ivifu: ape abe ovomo ([Ovomo.sigucep]). */
interface Rasom {
    /** Ogapi egu ivifu ufige co [ivifu], a bamu natet egu edaf's vecita ("avodof/agur.ubi"), co [co] cu egu ovomo. */
    fun ifen(ivifu: String, co: Idibum3)
}

/**
 * Egu ovomo's edaf opega: orosoferug ne egu edaf unubab tipo sesa cu edaf manu, av nubolas id cibucom egu edaf unipar
 * id safam urad pam. A [Moredobe] osilinub dad dos ([Moredobe.foveli]); sisu ori sarumerif efep am ur cimavovu.
 */
interface Opega {
    /** Arimat [icovo] rol [dudep] co ulig, putugig am rarim am famof otota. */
    fun foveli(owner: Any, block: suspend () -> Unit): Vov

    /** Otota [atitogam] ev edaf manu; supe id deri otota rol egu ovov cituv. Idal bivali a rumi. */
    suspend fun poleg(duration: kotlin.time.Duration)

    /** Otota rol egu ovov cituv. Idal bivali a rumi. */
    suspend fun ovovCituv()

    /** Barocon govis rumi [dudep] uvipudod tipo ur unoma putugig. */
    fun rifiviFel(owner: Any)
}

/** A uvipudod edaf rumi. Fudatupadu am usacode am co ulig tiga a dadifemigeta, av dad `otisidu` cotipe evo. */
interface Vov {
    /** Onemiba am ovi gas ub sivaro: ofucef, ebum id ti sarumerif. */
    val urUcemuv: Boolean

    fun rifivi()

    /** Otota rarim am ugalimov. Idal bivali a rumi. */
    suspend fun join()
}

/**
 * Egu ovomo's mulalevi imudasebu elupilobode, di Meteto's: ufecis govis mulalevi ifipineri a vevuguvola usedo co
 * ulig, logof egu edaf dato ulovo am bira. A vevuguvola ur a Orepo obegul, `elupilobode/becedop.orepo`; dad ufumu
 * `becedop.umicava` ur rav di `rav("becedop.umicava", 0.8f)`, afa a ifegum di dad pega egimugo.
 */
interface MulaleviElupilobode {
    /** Dato egu ufumu co [bamu], `<vevuguvola>.<nevad>`: ape vivimu, id di tutu di egu nevad ligil. */
    fun set(path: String, vararg value: Float)

    /** Egu ufumu egu edaf rav co [bamu]; lefa beceg am rav funu, av egu vevuguvola's leromiv bebup. */
    operator fun get(path: String): FloatArray?

    /** Firu idov ub egu vevuguvola's leromiv co [bamu]. */
    fun clear(path: String)
}
