//! How deep a text nests, told from its tokens before it is parsed: rust-analyzer's and Taplo's parsers recurse once a level, and so
//! does their tree (rowan's) as it is made and dropped, so a text nested past what the thread's stack holds would end the program.
//! Such a text is not parsed ([MAX_RUST], [MAX_TOML]); no code a person or a generator writes nests near either.

use logos::Logos;
use parser::{Edition, LexedStr, SyntaxKind as Rust};
use taplo::syntax::SyntaxKind as Toml;

/// The most levels ([rust]) of Rust that is parsed: a tree of 8,000 levels takes about 2 s to make (rowan hashes a level's
/// whole depth again as its cache grows), and 1 KB of stack a level.
pub const MAX_RUST: usize = 8_192;

/// The most levels ([toml]) of TOML that is parsed: each level of an array over lines is indented once more, so the text
/// formatted grows with the square of its depth.
pub const MAX_TOML: usize = 1_024;

/// The levels open, one inside another: each bracket's, and, within it, one for each sign that may nest what follows it.
struct Levels<K> {
    /// Each open bracket's closing one, and what stood before it in the one it is in ([run], [lasting]).
    outer: Vec<(K, usize, usize)>,
    /// The signs since the last separator in the innermost bracket: `!!!a`, `a + b + c` and `a.b.c` nest a level each.
    run: usize,
    /// Those of [run] a comma does not end: `A<B, A<B, ...` and `|a, b| |a, b| ...`.
    lasting: usize,
    /// The levels of [outer].
    held: usize,
    deepest: usize,
}

impl<K: PartialEq> Levels<K> {
    fn new() -> Self {
        Self { outer: Vec::new(), run: 0, lasting: 0, held: 0, deepest: 0 }
    }

    /// A bracket [closing] closes.
    fn open(&mut self, closing: K) {
        self.outer.push((closing, self.run, self.lasting));
        self.held += self.run + 1;
        (self.run, self.lasting) = (0, 0);
        self.reached();
    }

    /// A closing bracket: one that closes another kind is an error the parsers read on from inside the open one.
    fn close(&mut self, closing: K) {
        if let Some((_, run, lasting)) = self.outer.pop_if(|(k, ..)| *k == closing) {
            self.held -= run + 1;
            (self.run, self.lasting) = (run, lasting);
        }
    }

    fn sign(&mut self, lasting: bool) {
        self.run += 1;
        self.lasting += lasting as usize;
        self.reached();
    }

    /// What follows stands beside what came before, not in it.
    fn separated(&mut self) {
        self.run = self.lasting;
    }

    fn ended(&mut self) {
        (self.run, self.lasting) = (0, 0);
    }

    fn reached(&mut self) {
        self.deepest = self.deepest.max(self.held + self.run);
    }
}

/// At least as many levels as rust-analyzer's parser nests [text].
pub fn rust(text: &str) -> usize {
    let tokens = LexedStr::new(Edition::CURRENT, text);
    let mut levels = Levels::new();
    let mut closed_block = false;
    let mut before = Rust::COMMA;
    for i in 0..tokens.len() {
        let kind = tokens.kind(i);
        if kind.is_trivia() {
            continue;
        }
        // After a block, a word starts the next statement, item or arm; but `else` goes on with the `if` it nests in.
        if std::mem::take(&mut closed_block) && (kind == Rust::IDENT || kind.is_keyword(Edition::CURRENT) && kind != Rust::ELSE_KW) {
            levels.separated();
        }
        match kind {
            Rust::L_CURLY => levels.open(Rust::R_CURLY),
            Rust::L_PAREN => levels.open(Rust::R_PAREN),
            Rust::L_BRACK => levels.open(Rust::R_BRACK),
            Rust::R_CURLY | Rust::R_PAREN | Rust::R_BRACK => {
                levels.close(kind);
                closed_block = kind == Rust::R_CURLY;
            }
            Rust::SEMICOLON => levels.ended(),
            // Where it stands for an operand it separates nothing: the parser passes over it and reads on (`::, ::, ...`).
            Rust::COMMA if !awaits_operand(before) => levels.separated(),
            Rust::L_ANGLE | Rust::PIPE => levels.sign(true),
            _ if kind.is_punct() || kind.is_keyword(Edition::CURRENT) => levels.sign(false),
            _ => {}
        }
        before = kind;
    }
    levels.deepest
}

/// Whether more has to follow the sign [kind].
fn awaits_operand(kind: Rust) -> bool {
    use Rust::*;
    // What may end a value, a type, a pattern or a path (`a?`, `!`, `a::*`, `_`, `..`, `A<B>`) does not.
    kind.is_punct() && !matches!(kind, R_CURLY | R_PAREN | R_BRACK | R_ANGLE | SHR | QUESTION | BANG | STAR | UNDERSCORE | DOT2 | PIPE)
}

/// At least as many levels as Taplo's parser nests [text], and its keys' tables with it.
pub fn toml(text: &str) -> usize {
    let mut levels = Levels::new();
    for kind in Toml::lexer(text) {
        match kind {
            Toml::BRACKET_START => levels.open(Toml::BRACKET_END),
            Toml::BRACE_START => levels.open(Toml::BRACE_END),
            Toml::BRACKET_END | Toml::BRACE_END => levels.close(kind),
            Toml::PERIOD => levels.sign(false),
            // A dotted key ends with its line.
            Toml::COMMA | Toml::NEWLINE => levels.ended(),
            _ => {}
        }
    }
    levels.deepest
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{line_folds, parsed, toml_format};
    use syntax::{AstNode, NodeOrToken, SourceFile, WalkEvent};

    /// How deep the tree rust-analyzer makes of [text] is.
    fn depth(text: &str) -> usize {
        let (mut depth, mut deepest) = (0usize, 0);
        for event in SourceFile::parse(text, Edition::CURRENT).tree().syntax().preorder_with_tokens() {
            match event {
                WalkEvent::Enter(NodeOrToken::Node(_)) => depth += 1,
                WalkEvent::Leave(NodeOrToken::Node(_)) => depth -= 1,
                _ => {}
            }
            deepest = deepest.max(depth);
        }
        deepest
    }

    /// Rust nested [n] levels in each way it nests.
    fn nested(n: usize) -> Vec<String> {
        let r = |s: &str| s.repeat(n);
        vec![
            format!("fn f() {}{}", r("{\n"), r("}\n")),
            format!("fn f() {}", r("{\n")),
            format!("const A: i32 = {}1{};", r("("), r(")")),
            format!("const A: i32 = {}{};", r("[\n"), r("]\n")),
            format!("m!{{{}{}}}", r("(\n"), r(")\n")),
            format!("const A: i32 = {}1;", r("!")),
            format!("const A: i32 = 1{};", r("+1")),
            format!("fn f() {{ a{}; }}", r("=a")),
            format!("fn f() {{ a{}; }}", r(".a\n")),
            format!("fn f() {{ a{}; }}", r(".a(|b, c| {})")),
            format!("fn f() {{ if a {{\n}} {} }}", r("else if a {\n} ")),
            format!("fn f() {{ {}1; }}", r("||")),
            format!("fn f() {{ {}1; }}", r("|a, b| ")),
            format!("fn f() {{ {}1; }}", r("return ")),
            format!("fn f() {{ {}1{} }}", r("match a { _ => "), r("}")),
            format!("type A = {}u8{};", r("B<"), r(">")),
            format!("type A = {}u8{};", r("B<u8, "), r(">")),
            format!("type A = {}u8;", r("&")),
            format!("{}{}", r("mod a {\n"), r("}\n")),
            format!("use {}a{};", r("{"), r("}")),
            format!("use a{};", r("::a")),
            format!("fn f() {{ let {}a{} = 1; }}", r("("), r(")")),
        ]
    }

    #[test]
    fn rust_nested_past_the_most_is_not_parsed() {
        for text in nested(100_000) {
            assert_eq!(Some(vec![]), parsed(move || line_folds(&text)));
        }
    }

    /// The levels told from the tokens bound the tree's: where they are few, so is the stack the parse takes.
    #[test]
    fn the_tree_is_no_deeper_than_its_tokens_tell() {
        parsed(tree_against_tokens).expect("a tree deeper than its tokens tell");
    }

    fn tree_against_tokens() {
        for text in nested(300) {
            let levels = rust(&text);
            assert!(levels >= 300, "{levels}: {}", &text[..60]);
            assert!(depth(&text) <= 5 * levels + 20, "{} nodes at {levels} levels: {}", depth(&text), &text[..60]);
        }
        // Any order of the words that nest, made from a fixed seed.
        const WORDS: [&str; 34] = [
            "{", "}", "(", ")", "[", "]", "<", ">", "|", "||", "!", "&", "*", "-", "+", "=", ".", "::", ",", ";", "=>", "->", ":", "#",
            "a", "1", "if", "else", "match", "return", "fn", "mod", "let", "impl",
        ];
        let mut seed = 40u64;
        let mut next = |below: usize| {
            seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
            (seed >> 33) as usize % below
        };
        for _ in 0..2_000 {
            // A few words over and over nest where all of them would soon close what they opened.
            let some: Vec<&str> = (0..1 + next(8)).map(|_| WORDS[next(WORDS.len())]).collect();
            let text = some.join(" ").repeat(200);
            let levels = rust(&text);
            assert!(depth(&text) <= 5 * levels + 20, "{} nodes at {levels} levels: {some:?}", depth(&text));
        }
    }

    #[test]
    fn a_long_text_that_does_not_nest_is_parsed() {
        let functions = "/// A.\n#[inline]\npub fn f<T: A<B>>(a: &T, b: u8) -> u8 { if a.b(b) { 1 } else { !b } }\nconst A: [u8; 2] = [1, 2];\n".repeat(5_000);
        assert!(rust(&functions) < 100, "{}", rust(&functions));
        assert!(rust(&format!("const A: &[(u8, i8)] = &[{}];", "(1, -1), ".repeat(50_000))) < 100);
        assert!(toml(&"[[a.b]]\nc.d = { e = [1, 2], f = \"[[[[\" }\n".repeat(20_000)) < 100);
    }

    #[test]
    fn toml_nested_past_the_most_is_not_formatted() {
        let r = |s: &str| s.repeat(100_000);
        for text in [
            format!("a = {}{}\n", r("["), r("]")),
            format!("a = {}1{}\n", r("{a="), r("}")),
            format!("a = {}\n", r("[\n")),
            format!("a{} = 1\n", r(".a")),
            format!("[a{}]\nb = 1\n", r(".a")),
        ] {
            let config = text.clone();
            let why = Err("it nests more than 1024 levels deep".to_string());
            assert_eq!(Some(why.clone()), parsed(move || toml_format::format(&text, None, "  ", None)));
            let (dir, file) = (std::path::Path::new("/w"), std::path::Path::new("/w/a.toml"));
            assert_eq!(Some(why), parsed(move || toml_format::format("a = 1\n", Some(file), "  ", Some((&config, dir)))));
        }
        let text = format!("a = {}{}\n", "[".repeat(1_000), "]".repeat(1_000));
        assert!(parsed(move || toml_format::format(&text, None, "  ", None)).unwrap().is_ok());
    }
}
