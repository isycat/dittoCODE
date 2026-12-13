package ditto.ide.code.kotlin

import ditto.ide.code.Place

// What Kotlin's refactorings find and make, as the editors read it: the same in both programs, whichever runs the analysis.

/**
 * The variable introduced: the [change] that makes it, the range of its name in the declaration ([declared], in
 * the text made, the first name of a destructuring declaration's) and of each use of that name the change wrote
 * ([uses]), for its name to be edited in place, where the caret goes, and the names suggested for it, best first
 * ([suggestions], the first the one written).
 */
class KotlinIntroduced(val change: KotlinChange, val declared: IntRange, val uses: List<IntRange>, val caret: Int, val names: List<String>, val suggestions: List<String> = names)




/** How the variable is written: `var` rather than `val`, its type written out, and taken apart ([destructure]). */
class KotlinIntroduceOptions(val all: Boolean = true, val isVar: Boolean = false, val explicitType: Boolean = false, val destructure: Boolean = true)




/** A place a variable can be declared in: the code it [ranges] over, named by its first line ([label]), the [occurrences] there, and the names a destructuring declaration would take, where one can. */
class KotlinIntroduceScope(val ranges: IntRange, val label: String, val occurrences: List<IntRange>, val destructuring: List<String>?)




/** An expression that can be introduced as a variable: its [range], its text shortened to one line ([label]), where it can be declared, innermost first. */
class KotlinIntroduceCandidate(val range: IntRange, val label: String, val scopes: List<KotlinIntroduceScope>)




/** What can be introduced at a selection: the expressions, innermost first (one where something was selected), or [why] nothing can. */
class KotlinIntroduceCandidates(val candidates: List<KotlinIntroduceCandidate>, val why: String?)




/** The variable [introduced], or [why] it could not be; [caret] is where the change leaves the caret, as line and column of the text it makes. */
class KotlinIntroducedVariable(val introduced: KotlinIntroduced?, val why: String?, val caret: Place? = null)




/**
 * The declaration's type written out, or taken away (IntelliJ's "Specify type explicitly" while the name is typed):
 * the edit [before] the declared name (the imports the type needs) and the one [after] it (`: Type`, and the type
 * arguments a call no longer needs or needs again), each as it changes the text as it now is, the [after] one at
 * offsets from the name's end; [back] undoes it. [written] says whether the text as it now is has the type.
 */
class KotlinTypeWriting(val written: Boolean, val before: KotlinShift?, val after: KotlinShift?, val back: KotlinTypeWriting?)




/** Text from [start] to [end] that reads [old], put as [text]. */
class KotlinShift(val start: Int, val end: Int, val old: String, val text: String)




/** Code that can be extracted as a function: its [range], its text on one line ([label]), and where the function can go ([targets]), innermost first. */
class KotlinExtractCandidate(val range: IntRange, val label: String, val targets: List<String>)




/** What can be extracted at a selection: the code, innermost first (one where something was selected), or [why] nothing can. */
class KotlinExtractCandidates(val candidates: List<KotlinExtractCandidate>, val why: String?)




/**
 * The function [extracted], or [why] it could not be; [caret] is where the change leaves the caret, as line and
 * column of the text it makes; [conflicts] what it breaks, which the person sees before it is made.
 */
class KotlinExtractedFunction(val extracted: KotlinExtracted?, val why: String?, val conflicts: List<String> = emptyList())




/**
 * What inlining at an offset of a file holding its text would inline (KotlinInline): [title] ("Inline Function"),
 * the [choices] IntelliJ's dialog offers (none where it inlines at once), and for each, the ranges of this text it
 * changes; or [why] it cannot. Null where there is nothing there to inline.
 */
class KotlinInlineOffer(val title: String, val choices: List<String>, val marks: List<List<IntRange>>, val why: String?)




/**
 * The function extracted: the [change] that makes it, where its name is in the declaration ([declared], in the text
 * made) and in each call ([calls]), where the caret goes, the names suggested for it, the first the one written, and
 * what it breaks ([conflicts], IntelliJ's messages: what the code reads that the function cannot), which the person
 * sees before it is made.
 */
class KotlinExtracted(
    val change: KotlinChange, val declared: IntRange, val calls: List<IntRange>, val caret: Int, val name: String, val suggestions: List<String>,
    val conflicts: List<String> = emptyList(),
)


/**
 * What inlining makes ([KotlinAnalyses.inline]): [title] ("Inline Function"), each file it changes with the text it was
 * worked out on and the edits to it; or [why] it cannot. Where the text it makes has an error the text had not, that is
 * a [conflict] the person sees before it is made.
 */
class KotlinInlined(val title: String, val files: Map<String, Pair<String, List<KotlinEdit>>>, val why: String?, val conflict: String? = null)
