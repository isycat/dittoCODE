//! TOML formatted by Taplo's formatter, as Even Better TOML formats it in VS Code (taplo-lsp's `format`): the
//! editor's indent, then the `[formatting]` of the file's `.taplo.toml` or `taplo.toml`, then that of each `[[rule]]`
//! whose `include` (and not `exclude`) matches the file, a rule with `keys` for those keys alone, over the rest. A file
//! the configuration's own `include` / `exclude` leaves out is not formatted, as Taplo leaves it. Parts that do not
//! parse are left as they are.

use crate::nesting;
use globset::{Glob, GlobSet, GlobSetBuilder};
use serde_json::Value;
use std::path::{Path, PathBuf};
use taplo::formatter::{self, Options, OptionsIncomplete};
use taplo::parser::Parse;

/// [text] formatted, with `\n` line breaks (the editor keeps the file's own). [config] is the text of the configuration
/// file and its directory, where there is one; [path] the file's, matched against its globs. An error says what in
/// the configuration could not be read, or that it leaves the file out.
pub fn format(text: &str, path: Option<&Path>, indent: &str, config: Option<(&str, &Path)>) -> Result<String, String> {
    let mut options = Options { indent_string: indent.to_string(), ..Default::default() };
    let mut scopes: Vec<(String, OptionsIncomplete)> = Vec::new();
    if let (Some((config_text, base)), Some(path)) = (config, path) {
        let parse = parse(config_text)?;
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
    let parse = parse(text)?;
    let errors: Vec<_> = parse.errors.iter().map(|e| e.range).collect();
    formatter::format_with_path_scopes(parse.into_dom(), options, &errors, scopes).map_err(|e| format!("a rule's keys are no key pattern: {e}"))
}

/// [text] as Taplo parses it, unless it nests deeper than the stack is made for ([nesting]).
fn parse(text: &str) -> Result<Parse, String> {
    if nesting::toml(text) > nesting::MAX_TOML {
        return Err(format!("it nests more than {} levels deep", nesting::MAX_TOML));
    }
    Ok(taplo::parser::parse(text))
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

/// The schema a Taplo configuration gives a file, as Taplo's `add_from_config` and `is_schema_enabled` read it.
pub enum ConfigSchema {
    /// It names none for the file.
    None,
    /// A `schema = { enabled = false }` that holds for the file turns schemas off for it.
    Off,
    /// A `url`.
    Url(String),
    /// A `path`, absolute or from the configuration's directory.
    Path(String),
}

/// The schema [config] (its text and directory) names for the file at [path]: the last `[[rule]]` without `keys` whose
/// `include` (`**` where none) and not `exclude` match, else the top-level `[schema]` where the configuration's own
/// `include` (`**/*.toml` where none) matches. Rules with `keys` name none, as Taplo's options say.
pub fn config_schema(path: &Path, config_text: &str, base: &Path) -> Result<ConfigSchema, String> {
    let parse = parse(config_text)?;
    if !parse.errors.is_empty() {
        return Err(format!("it does not parse: {}", parse.errors[0]));
    }
    let value = serde_json::to_value(parse.into_dom()).map_err(|e| e.to_string())?;
    let named = |schema: &Value| -> Result<Option<ConfigSchema>, String> {
        let Some(schema) = schema.as_object() else { return Err("schema is a table".into()) };
        if schema.get("enabled").and_then(Value::as_bool) == Some(false) {
            return Ok(Some(ConfigSchema::Off));
        }
        // As Taplo's `Options::prepare`: a path overrides a url.
        if let Some(p) = schema.get("path") {
            return p.as_str().map(|p| Some(ConfigSchema::Path(p.to_string()))).ok_or_else(|| "a schema's path is a string".into());
        }
        if let Some(u) = schema.get("url") {
            return u.as_str().map(|u| Some(ConfigSchema::Url(u.to_string()))).ok_or_else(|| "a schema's url is a string".into());
        }
        Ok(None)
    };
    let mut found = None;
    if let Some(rules) = value.get("rule") {
        let Some(rules) = rules.as_array() else { return Err("rule is an array of tables".into()) };
        for rule in rules {
            let Some(schema) = rule.get("schema") else { continue };
            if rule.get("keys").is_some() || !matches(rule, base, path, &["**"])? {
                continue;
            }
            match named(schema)? {
                Some(ConfigSchema::Off) => return Ok(ConfigSchema::Off),
                Some(s) => found = Some(s),
                None => {}
            }
        }
    }
    if let Some(s) = found {
        return Ok(s);
    }
    match value.get("schema") {
        Some(schema) => match named(schema)? {
            Some(ConfigSchema::Off) => Ok(ConfigSchema::Off),
            Some(s) if matches(&value, base, path, &["**/*.toml"])? => Ok(s),
            _ => Ok(ConfigSchema::None),
        },
        None => Ok(ConfigSchema::None),
    }
}
