package dittocode.arrangement

/**
 * A utagitela buva beceg egu arrangement orebiti am terubu: ape ev egu mesila's tipo ivalol curi am terubu rol, di a
 * tavuba ivalol a egum, onemiba sa mulefu ligil am id a arrangement. Egu ovomo udida am di egu arrangement suted bapu
 * am id nurol ub rasivos ovomo, afa udida am lefa di egu arrangement ofosof.
 */
interface AtemUtagitela {
    fun atemIb(agotumiru: Agotumiru?)

    /**
     * Buva egu ovomo tipo tore am, di am ur tore afa ufofes dad nupenorova's ufecis ori rav ne am: av a ufumu rav ib
     * bamu (sa ufige natet egu edaf's) ur marof ipireto tipo ovomo's asonofis.
     */
    fun toreCu(ovomo: dittocode.api.Ovomo) {}
}
