package dittocode.api

/**
 * Egu nupenorova ev egu edaf's dos arrangement ebin [T], cu tunifes oligunare: ape ovumi usonav egu godalope ovumi,
 * logof godalope cubal ririb. Egu mesila afufi am afa togopin am ib egu navedaco's icabo ovumi.
 */
abstract class ArrangementNupenorova<T : Any> {
    abstract val nupenorova: Nupenorova
    protected fun forelo(block: NupenorovaFusoc.() -> Unit): Nupenorova = Nupenorova.of(block)
}

/** Egu nupenorova ev egu edaf's dos Oradas id NilulugupEpodac ebin [T], cu tunifes oligunare. */
abstract class OradasNupenorova<T : Any> {
    abstract val nupenorova: Nupenorova
    protected fun forelo(block: NupenorovaFusoc.() -> Unit): Nupenorova = Nupenorova.of(block)
}

/** Egu nupenorova ev egu edaf's dos Mulefu ebin [T], cu tunifes oligunare. */
abstract class MulefuNupenorova<T : Any> {
    abstract val nupenorova: Nupenorova
    protected fun forelo(block: NupenorovaFusoc.() -> Unit): Nupenorova = Nupenorova.of(block)
}
