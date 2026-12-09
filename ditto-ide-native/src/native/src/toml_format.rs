//! TOML formatted by Taplo's formatter, as Even Better TOML formats it in VS Code (taplo-lsp's `format`): the
//! editor's indent, then the `[formatting]` of the file's `.taplo.toml` or `taplo.toml`, then that of each `[[rule]]`
//! whose `include` (and not `exclude`) matches the file, a rule with `keys` for those keys alone, over the rest. A file
//! the configuration's own `include` / `exclude` leaves out is not formatted, as Taplo leaves it. Parts that do not
//! parse are left as they are.

use globset::{Glob, GlobSet, GlobSetBuilder};
use serde_json::Value;
use std::path::{Path, PathBuf};
use taplo::formatter::{self, Options, OptionsIncomplete};

/// [text] formatted, with `\n` line breaks (the editor keeps the file's own). [config] is the text of the configuration
/// file and its directory, where there is one; [path] the file's, matched against its globs. An error says what in
/// the configuration could not be read, or that it leaves the file out.
pub fn format(text: &str, path: Option<&Path>, indent: &str, config: Option<(&str, &Path)>) -> Result<String, String> {
    let mut options = Options { indent_string: indent.to_string(), ..Default::default() };
    let mut scopes: Vec<(String, OptionsIncomplete)> = Vec::new();
    if let (Some((config_text, base)), Some(path)) = (config, path) {
        let parse = taplo::parser::parse(config_text);
        if !parse.errors.is_empty() {
            return Err(format!("it does not parse: {}", parse.errors[0]));
        }
        let value = serde_json::to_value(parse.into_dom()).map_err(|e| e.to_string())?;
        // As Taplo's `Config::prepare`: `**/*.toml` where it names no `include`.
        if !matches(&value, base, path, &["**/*.toml"])? {
            return Err("its include and exclude leave this file out".into());
        }
        if let Some(formatting) = value.get("formatting") {
            options.update(incomplete(formatting, "[formatting]")?);
        }
        if let Some(rules) = value.get("rule") {
            let Some(rules) = rules.as_array() else { return Err("rule is an array of tables".into()) };
            for rule in rules {
                let Some(formatting) = rule.get("formatting") else { continue };
                if !matches(rule, base, path, &["**"])? {
                    continue;
                }
                let rule_options = incomplete(formatting, "a rule's formatting")?;
                match rule.get("keys") {
                    None => options.update(rule_options),
                    // Only the rule's own options, laid over the file's where its keys are, as Taplo's `format_scopes`.
                    Some(keys) => {
                        let Some(keys) = keys.as_array() else { return Err("a rule's keys are an array".into()) };
                        for key in keys {
                            let Some(key) = key.as_str() else { return Err("a rule's keys are strings".into()) };
                            scopes.push((key.to_string(), rule_options.clone()));
                        }
                    }
                }
            }
        }
    }
    // The editor keeps the file's line breaks; the text it gets has `\n` alone.
    options.crlf = false;
    for (_, scoped) in &mut scopes {
        scoped.crlf = None;
    }
    let parse = taplo::parser::parse(text);
    let errors: Vec<_> = parse.errors.iter().map(|e| e.range).collect();
    formatter::format_with_path_scopes(parse.into_dom(), options, &errors, scopes).map_err(|e| format!("a rule's keys are no key pattern: {e}"))
}

/// A `[formatting]` table's options, typed as Taplo reads them (snake_case keys; one it has not is passed over, as Taplo passes it over).
fn incomplete(formatting: &Value, what: &str) -> Result<OptionsIncomplete, String> {
    serde_json::from_value(formatting.clone()).map_err(|e| format!("{what}: {e}"))
}

/// Whether [table]'s `include` ([default] where it has none) and not its `exclude` match [path], relative patterns
/// joined to the configuration's directory [base], as Taplo's `make_absolute` joins them.
fn matches(table: &Value, base: &Path, path: &Path, default: &[&str]) -> Result<bool, String> {
    let set = |key: &str| -> Result<Option<GlobSet>, String> {
        let Some(patterns) = table.get(key) else { return Ok(None) };
        let Some(patterns) = patterns.as_array() else { return Err(format!("{key} is an array of globs")) };
        let mut builder = GlobSetBuilder::new();
        for pattern in patterns {
            let Some(pattern) = pattern.as_str() else { return Err(format!("{key} is an array of globs")) };
            let absolute = normalize(&base.join(pattern)).to_string_lossy().into_owned();
            builder.add(Glob::new(&absolute).map_err(|e| format!("{key}: {e}"))?);
        }
        builder.build().map(Some).map_err(|e| e.to_string())
    };
    let include = match set("include")? {
        Some(set) => set,
        None => {
            let mut builder = GlobSetBuilder::new();
            for pattern in default {
                builder.add(Glob::new(pattern).map_err(|e| e.to_string())?);
            }
            builder.build().map_err(|e| e.to_string())?
        }
    };
    let excluded = set("exclude")?.is_some_and(|set| set.is_match(path));
    Ok(include.is_match(path) && !excluded)
}

/// [path] as Taplo writes a pattern's path: on Windows with `/` for `\\`, which a glob reads as an escape.
fn normalize(path: &Path) -> PathBuf {
    let text = path.to_string_lossy();
    if cfg!(windows) { PathBuf::from(text.replace('\\', "/")) } else { PathBuf::from(text.into_owned()) }
}
