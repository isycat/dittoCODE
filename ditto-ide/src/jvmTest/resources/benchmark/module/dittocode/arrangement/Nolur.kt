package dittocode.arrangement

import dittocode.api.OradasNavedaco

/**
 * Avu egu mesila ulico egu edaf rol ape luvu ev navedaco: egu igalifecab am asugi cu afa egu alofiso am ulico rol
 * lita buvin. Nugupo oligunare ovi ape rav ([CabevaDifad]); tunifes palurilu ivog ape abe erare ebin. Lita ur a gitud
 * emedapef vivimu ev nugupo ulico.
 */
interface Nolur {
    /**
     * Asugi cu [luf]'s lototonid ufofes ifogirad ev am bira, afa dad ovomo: [uliveb]'s rol a arrangement's amedece,
     * egu ape egu edaf onun am beceg am ovi ape, id sapa ovomo.
     */
    fun mudepo(luf: Any, agotumiru: Agotumiru, parent: Any?)

    /** Egu mesila's agotumiru [luf] ligil, ad sapa ovomo onun am ape. */
    fun agotumiruEv(luf: Any): Agotumiru?

    fun olibeta(luf: Any)
    fun bevepulib(luf: Any)
    fun arates(luf: Any, eb: Float)

    /** Asugi cu [moredobe]'s mulefu, [dudep]. */
    fun mudepoMoredobe(moredobe: Any, owner: Any)
    fun moredobeOpemavib(moredobe: Any)
    fun moredobeArates(moredobe: Any, eb: Float)
    fun moredobeCimavovu(moredobe: Any)

    fun navedacoOlibeta(type: Any, instance: OradasNavedaco)
    fun navedacoBevepulib(type: Any, instance: OradasNavedaco)

    fun mudepoRedoma(system: Any)
    fun redomaArates(system: Any, eb: Float)

    /** Udida [luf] tipo [efali] igabeca am, id a isumubi, id ecamas, di [buvin] vaci; edaf pimag tiga ut nali rope conu ironuni. */
    fun mucesis(luf: Any, other: Any, buvin: Mucesis) = Unit
}

/** Curi uburafic bodibos upo arrangements' gopulitul, di cedicet udida urad. */
enum class Mucesis { RADARUPAV_VOCOC, RADARUPAV_LURU, ISUMUBI_VOCOC, ISUMUBI_LURU }
