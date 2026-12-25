package ditto.ide.textmate

import kotlin.time.TimeSource

/** vscode-textmate's `_tokenizeString` and its helpers, ported step for step, for one grammar. */
internal class Tokenizer(private val grammar: Grammar, private val clock: TimeSource) {
    class Result(val stack: StateStack, val stoppedEarly: Boolean)

    private class LocalStackElement(val scopes: AttributedScopeStack, val endPos: Int)

    private class Match(val captures: Array<Capture>, val ruleId: Int, val priorityMatch: Boolean = false)

    // One-time lazy rule/regex compilation (e.g. first embedded CSS/JS grammar load) is excluded from per-line time limits.
    private var compileNanos = 0L

    fun tokenize(line: OnigString, firstLine: Boolean, startPos: Int, startStack: StateStack, tokens: LineTokens, checkWhileConditions: Boolean, timeLimitMillis: Long): Result {
        val lineLength = line.content.length
        var stack = startStack
        var linePos = startPos
        var isFirstLine = firstLine
        var anchorPosition = -1
        if (checkWhileConditions) {
            val checked = checkWhileConditions(line, isFirstLine, linePos, stack, tokens)
            stack = checked.stack
            linePos = checked.linePos
            isFirstLine = checked.isFirstLine
            anchorPosition = checked.anchorPosition
        }
        val started = clock.markNow()
        val compileBase = compileNanos
        val timeLimitNanos = timeLimitMillis * 1_000_000L
        // The clock also runs while the machine is busy elsewhere or asleep, so one match, however long it seems to have
        // taken, uses up half the limit at most: a single pause never leaves a line plain.
        var spentNanos = 0L
        var readNanos = 0L
        while (true) {
            if (timeLimitMillis != 0L) {
                val now = started.elapsedNow().inWholeNanoseconds - (compileNanos - compileBase)
                spentNanos += minOf(now - readNanos, timeLimitNanos / 2)
                readNanos = now
                if (spentNanos >= timeLimitNanos) return Result(stack, true)
            }
            val r = matchRuleOrInjections(line, isFirstLine, linePos, stack, anchorPosition)
            if (r == null) {
                tokens.produce(stack, lineLength)
                return Result(stack, false)
            }
            val captures = r.captures
            val matchedRuleId = r.ruleId
            val hasAdvanced = captures.isNotEmpty() && captures[0].end > linePos
            if (matchedRuleId == END_RULE_ID) {
                val popped = stack.getRule(grammar) as BeginEndRule
                tokens.produce(stack, captures[0].start)
                stack = stack.withContentNameScopesList(stack.nameScopesList)
                handleCaptures(line, isFirstLine, stack, tokens, popped.endCaptures, captures)
                tokens.produce(stack, captures[0].end)
                val poppedStack = stack
                stack = stack.parent!!
                anchorPosition = poppedStack.getAnchorPos()
                if (!hasAdvanced && poppedStack.getEnterPos() == linePos) {
                    // The grammar pushed and popped a rule without advancing: it is taken to mean to stay.
                    stack = poppedStack
                    tokens.produce(stack, lineLength)
                    return Result(stack, false)
                }
            } else {
                val rule = grammar.getRule(matchedRuleId)
                tokens.produce(stack, captures[0].start)
                val beforePush = stack
                val scopeName = rule.getName(line.content, captures)
                val nameScopesList = stack.contentNameScopesList!!.pushAttributed(scopeName, grammar)
                stack = stack.push(matchedRuleId, linePos, anchorPosition, captures[0].end == lineLength, null, nameScopesList, nameScopesList)
                when (rule) {
                    is BeginEndRule -> {
                        handleCaptures(line, isFirstLine, stack, tokens, rule.beginCaptures, captures)
                        tokens.produce(stack, captures[0].end)
                        anchorPosition = captures[0].end
                        val contentName = rule.getContentName(line.content, captures)
                        stack = stack.withContentNameScopesList(nameScopesList.pushAttributed(contentName, grammar))
                        if (rule.endHasBackReferences) stack = stack.withEndRule(rule.getEndWithResolvedBackReferences(line.content, captures))
                        if (!hasAdvanced && beforePush.hasSameRuleAs(stack)) {
                            stack = stack.pop()!!
                            tokens.produce(stack, lineLength)
                            return Result(stack, false)
                        }
                    }
                    is BeginWhileRule -> {
                        handleCaptures(line, isFirstLine, stack, tokens, rule.beginCaptures, captures)
                        tokens.produce(stack, captures[0].end)
                        anchorPosition = captures[0].end
                        val contentName = rule.getContentName(line.content, captures)
                        stack = stack.withContentNameScopesList(nameScopesList.pushAttributed(contentName, grammar))
                        if (rule.whileHasBackReferences) stack = stack.withEndRule(rule.getWhileWithResolvedBackReferences(line.content, captures))
                        if (!hasAdvanced && beforePush.hasSameRuleAs(stack)) {
                            stack = stack.pop()!!
                            tokens.produce(stack, lineLength)
                            return Result(stack, false)
                        }
                    }
                    else -> {
                        val matching = rule as MatchRule
                        handleCaptures(line, isFirstLine, stack, tokens, matching.captures, captures)
                        tokens.produce(stack, captures[0].end)
                        stack = stack.pop()!!
                        if (!hasAdvanced) {
                            stack = stack.safePop()
                            tokens.produce(stack, lineLength)
                            return Result(stack, false)
                        }
                    }
                }
            }
            if (captures[0].end > linePos) {
                linePos = captures[0].end
                isFirstLine = false
            }
        }
    }

    private class WhileChecked(val stack: StateStack, val linePos: Int, val anchorPosition: Int, val isFirstLine: Boolean)

    private fun checkWhileConditions(line: OnigString, firstLine: Boolean, startPos: Int, startStack: StateStack, tokens: LineTokens): WhileChecked {
        var stack = startStack
        var linePos = startPos
        var isFirstLine = firstLine
        var anchorPosition = if (stack.beginRuleCapturedEOL) 0 else -1
        val whileRules = ArrayList<Pair<BeginWhileRule, StateStack>>()
        var node: StateStack? = stack
        while (node != null) {
            val rule = node.getRule(grammar)
            if (rule is BeginWhileRule) whileRules += rule to node
            node = node.pop()
        }
        while (whileRules.isNotEmpty()) {
            val (rule, ruleStack) = whileRules.removeAt(whileRules.lastIndex)
            val scanner = rule.compileWhileAG(ruleStack.endRule, isFirstLine, linePos == anchorPosition)
            val r = scanner.findNextMatch(line, linePos)
            if (r == null) {
                stack = ruleStack.pop()!!
                break
            }
            if (r.first != WHILE_RULE_ID) {
                stack = ruleStack.pop()!!
                break
            }
            val captures = r.second
            if (captures.isNotEmpty()) {
                tokens.produce(ruleStack, captures[0].start)
                handleCaptures(line, isFirstLine, ruleStack, tokens, rule.whileCaptures, captures)
                tokens.produce(ruleStack, captures[0].end)
                anchorPosition = captures[0].end
                if (captures[0].end > linePos) {
                    linePos = captures[0].end
                    isFirstLine = false
                }
            }
        }
        return WhileChecked(stack, linePos, anchorPosition, isFirstLine)
    }

    private fun matchRuleOrInjections(line: OnigString, isFirstLine: Boolean, linePos: Int, stack: StateStack, anchorPosition: Int): Match? {
        val matchResult = matchRule(line, isFirstLine, linePos, stack, anchorPosition)
        val injections = grammar.getInjections()
        if (injections.isEmpty()) return matchResult
        val injectionResult = matchInjections(injections, line, isFirstLine, linePos, stack, anchorPosition) ?: return matchResult
        if (matchResult == null) return injectionResult
        val matchScore = matchResult.captures[0].start
        val injectionScore = injectionResult.captures[0].start
        return if (injectionScore < matchScore || (injectionResult.priorityMatch && injectionScore == matchScore)) injectionResult else matchResult
    }

    private fun matchRule(line: OnigString, isFirstLine: Boolean, linePos: Int, stack: StateStack, anchorPosition: Int): Match? {
        val rule = stack.getRule(grammar)
        val compileStart = clock.markNow()
        val scanner = rule.compileAG(grammar, stack.endRule, isFirstLine, linePos == anchorPosition)
        compileNanos += compileStart.elapsedNow().inWholeNanoseconds
        val r = scanner.findNextMatch(line, linePos) ?: return null
        return Match(r.second, r.first)
    }

    private fun matchInjections(injections: List<Injection>, line: OnigString, isFirstLine: Boolean, linePos: Int, stack: StateStack, anchorPosition: Int): Match? {
        var bestRating = Int.MAX_VALUE
        var bestCaptures: Array<Capture>? = null
        var bestRuleId = 0
        var bestPriority = 0
        val scopes = stack.contentNameScopesList!!.scopeNames()
        for (injection in injections) {
            if (!injection.matcher(scopes)) continue
            val rule = grammar.getRule(injection.ruleId)
            val compileStart = clock.markNow()
            val scanner = rule.compileAG(grammar, null, isFirstLine, linePos == anchorPosition)
            compileNanos += compileStart.elapsedNow().inWholeNanoseconds
            val r = scanner.findNextMatch(line, linePos) ?: continue
            val start = r.second[0].start
            if (start >= bestRating) continue
            bestRating = start
            bestCaptures = r.second
            bestRuleId = r.first
            bestPriority = injection.priority
            if (bestRating == linePos) break
        }
        return bestCaptures?.let { Match(it, bestRuleId, bestPriority == -1) }
    }

    private fun handleCaptures(line: OnigString, isFirstLine: Boolean, stack: StateStack, tokens: LineTokens, captureRules: List<CaptureRule?>, captures: Array<Capture>) {
        if (captureRules.isEmpty()) return
        val text = line.content
        val len = minOf(captureRules.size, captures.size)
        val localStack = ArrayList<LocalStackElement>()
        val maxEnd = captures[0].end
        for (i in 0 until len) {
            val captureRule = captureRules[i] ?: continue
            val capture = captures[i]
            if (capture.length == 0) continue
            if (capture.start > maxEnd) break
            while (localStack.isNotEmpty() && localStack.last().endPos <= capture.start) {
                tokens.produceFromScopes(localStack.last().scopes, localStack.last().endPos)
                localStack.removeAt(localStack.lastIndex)
            }
            if (localStack.isNotEmpty()) tokens.produceFromScopes(localStack.last().scopes, capture.start) else tokens.produce(stack, capture.start)
            if (captureRule.retokenizeCapturedWithRuleId != 0) {
                val scopeName = captureRule.getName(text, captures)
                val nameScopesList = stack.contentNameScopesList!!.pushAttributed(scopeName, grammar)
                val contentName = captureRule.getContentName(text, captures)
                val contentNameScopesList = nameScopesList.pushAttributed(contentName, grammar)
                val stackClone = stack.push(captureRule.retokenizeCapturedWithRuleId, capture.start, -1, false, null, nameScopesList, contentNameScopesList)
                val sub = OnigString(text.substring(0, capture.end))
                tokenize(sub, isFirstLine && capture.start == 0, capture.start, stackClone, tokens, false, 0)
                continue
            }
            val captureScopeName = captureRule.getName(text, captures)
            if (captureScopeName != null) {
                val base = if (localStack.isNotEmpty()) localStack.last().scopes else stack.contentNameScopesList!!
                localStack += LocalStackElement(base.pushAttributed(captureScopeName, grammar), capture.end)
            }
        }
        while (localStack.isNotEmpty()) {
            tokens.produceFromScopes(localStack.last().scopes, localStack.last().endPos)
            localStack.removeAt(localStack.lastIndex)
        }
    }
}
