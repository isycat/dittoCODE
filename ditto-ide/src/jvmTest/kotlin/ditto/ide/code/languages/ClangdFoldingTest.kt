package ditto.ide.code.languages

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * The C-family folding as clangd folds: clangd 23.1.0's own folding tests (SemanticSelectionTests.cpp,
 * `PseudoParserWithoutLineFoldings` and `PseudoParserLineFoldingsOnly`), each range marked `[[ ]]` in the code, compared
 * as those tests compare them for lines: the same first and last lines, in any order.
 */
class ClangdFoldingTest {
    /** [annotated]'s code without its marks, and the ranges they mark, as first and last lines. */
    private fun annotations(annotated: String): Pair<String, List<Pair<Int, Int>>> {
        val code = StringBuilder()
        val open = ArrayList<Int>()
        val ranges = ArrayList<Pair<Int, Int>>()
        var i = 0
        fun line(offset: Int) = code.substring(0, offset).count { it == '\n' }
        while (i < annotated.length) {
            when {
                annotated.startsWith("[[", i) -> { open += code.length; i += 2 }
                annotated.startsWith("]]", i) -> { ranges += line(open.removeAt(open.lastIndex)) to line(code.length); i += 2 }
                else -> { code.append(annotated[i]); i++ }
            }
        }
        return code.toString() to ranges
    }

    private fun check(annotated: String, lineFoldingOnly: Boolean) {
        val (code, expected) = annotations(annotated)
        val found = ClangdFolding.lineFolds(code, lineFoldingOnly).let { lines -> (0 until lines.size / 2).map { lines[2 * it] to lines[2 * it + 1] } }
        assertEquals(expected.sortedWith(compareBy({ it.first }, { it.second })), found.sortedWith(compareBy({ it.first }, { it.second })), annotated)
    }

    @Test
    fun pseudoParserWithoutLineFoldings() {
        for (test in WITHOUT_LINE_FOLDINGS) check(test, lineFoldingOnly = false)
    }

    @Test
    fun pseudoParserLineFoldingsOnly() {
        for (test in LINE_FOLDINGS_ONLY) check(test, lineFoldingOnly = true)
    }

    private companion object {
        val WITHOUT_LINE_FOLDINGS = listOf(
            """
        #define FOO int foo() {\
          int Variable = 42; \
        }

        // Do not generate folding range for braces within macro expansion.
        FOO

        // Do not generate folding range within macro arguments.
        #define FUNCTOR(functor) functor
        void func() {[[
          FUNCTOR([](){});
        ]]}

        // Do not generate folding range with a brace coming from macro.
        #define LBRACE {
        void bar() LBRACE
          int X = 42;
        }
      """,
            """
        void func() {[[
          int Variable = 100;

          if (Variable > 5) {[[
            Variable += 42;
          ]]} else if (Variable++)
            ++Variable;
          else {[[
            Variable--;
          ]]}

          // Do not generate FoldingRange for empty CompoundStmts.
          for (;;) {}

          // If there are newlines between {}, we should generate one.
          for (;;) {[[

          ]]}
        ]]}
      """,
            """
        class Foo {[[
        public:
          Foo() {[[
            int X = 1;
          ]]}

        private:
          int getBar() {[[
            return 42;
          ]]}

          // Braces are located at the same line: no folding range here.
          void getFooBar() { }
        ]]};
      """,
            """
        // Range boundaries on escaped newlines.
        class Foo \
        \
        {[[  \
        public:
          Foo() {[[\
            int X = 1;
          ]]}   \
        ]]};
      """,
            """
        /*[[ Multi
          * line
          *  comment
          ]]*/
      """,
            """
        //[[ Comment
        // 1]]

        //[[ Comment
        // 2]]

        // No folding for single line comment.

        /*[[ comment 3
        ]]*/

        /*[[ comment 4
        ]]*/

        /*[[ foo */
        /* bar ]]*/

        /*[[ foo */
        // baz
        /* bar ]]*/

        /*[[ foo */
        /* bar*/
        // baz]]

        //[[ foo
        /* bar */]]
      """,
            """
        //Ignore non-conditional directives
        #define A 1

        void func() {[[
          int Variable = 100;

          #ifdef FOO[[
            Variable = 1;
            #if 1[[
                Variable = 4;
            ]]#endif
          ]]#else[[
            Variable = 2;
            //handle nested directives
            #if 1[[
              Variable = 3;
            ]]#endif
          ]]#endif


          ]]}
      """,
            """
        int Variable = 0;
        #if defined(WALDO)
            Variable = 1;
        #
      """,
            """
        int Variable = 0;
        #if defined(WALDO)[[
            Variable = 1;
        ]]#elif 1[[
            Variable = 2;
        ]]#else
            Variable = 3;
        #
      """,
            """
        #pragma region R1[[

        #pragma region R2[[
         constexpr int a = 2;
        ]]#pragma endregion

        ]]#pragma endregion
      """,
            """
        #pragma region[[
        ]]#pragma endregion

        #pragma /*comment1*/ region /*comment2*/name[[
        ]]#pragma endregion
      """,
        )

        val LINE_FOLDINGS_ONLY = listOf(
            """
        void func(int a) {[[
            a++;]]
        }
      """,
            """
        // Always exclude last line for brackets.
        void func(int a) {[[
          if(a == 1) {[[
            a++;]]
          } else if (a == 2){[[
            a--;]]
          } else {  // No folding for 2 line bracketed ranges.
          }]]
        }
      """,
            """
        /*[[ comment
        * comment]]
        */

        /* No folding for this comment.
        */

        // No folding for this comment.

        //[[ 2 single line comment.
        // 2 single line comment.]]

        //[[ >=2 line comments.
        // >=2 line comments.
        // >=2 line comments.]]

        //[[ foo\
        bar\
        baz]]

        /*[[ foo */
        /* bar */]]
        /* baz */

        /*[[ foo */
        /* bar]]
        * This does not fold me */

        //[[ foo
        /* bar */]]
      """,
            """
        #pragma region abc[[
        constexpr int a = 2;
        ]]
        #pragma endregion
      """,
        )
    }
}
