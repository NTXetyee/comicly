//! Host imports for Aidoku sources. Ported from aidoku-rs `crates/test-runner/src/imports`
//! (MIT, © Skittyblock; see NOTICE), moved from wasmer to wasmi.

use super::WasmEnv;
use ::std::collections::HashSet;
use wasmi::{Error, Linker, Module, Val};

mod defaults;
mod env;
mod html;
mod js;
mod net;
mod std;

macro_rules! register {
    ($linker:expr, $done:expr, $module:literal, { $($name:literal => $f:path),* $(,)? }) => {
        $(
            $linker.func_wrap($module, $name, $f)?;
            $done.insert(($module, $name));
        )*
    };
}

pub fn register(linker: &mut Linker<WasmEnv>, module: &Module) -> anyhow::Result<()> {
    let mut done: HashSet<(&str, &str)> = HashSet::new();
    register!(linker, done, "env", {
        "abort" => env::abort,
        "print" => env::print,
        "sleep" => env::sleep,
        "send_partial_result" => env::send_partial_result,
    });
    register!(linker, done, "std", {
        "destroy" => std::destroy,
        "buffer_len" => std::buffer_len,
        "read_buffer" => std::read_buffer,
        "current_date" => std::current_date,
        "utc_offset" => std::utc_offset,
        "parse_date" => std::parse_date,
    });
    register!(linker, done, "defaults", {
        "get" => defaults::get,
        "set" => defaults::set,
    });
    register!(linker, done, "html", {
        "parse" => html::parse,
        "parse_fragment" => html::parse_fragment,
        "escape" => html::escape,
        "unescape" => html::unescape,
        "kind" => html::kind,
        "child_nodes" => html::child_nodes,
        "has_attr" => html::has_attr,
        "set_attr" => html::set_attr,
        "remove_attr" => html::remove_attr,
        "set_text" => html::set_text,
        "set_html" => html::set_html,
        "prepend" => html::prepend,
        "append" => html::append,
        "children" => html::children,
        "base_uri" => html::base_uri,
        "own_text" => html::own_text,
        "data" => html::data,
        "id" => html::id,
        "tag_name" => html::tag_name,
        "class_name" => html::class_name,
        "has_class" => html::has_class,
        "add_class" => html::add_class,
        "remove_class" => html::remove_class,
        "parent" => html::parent,
        "siblings" => html::siblings,
        "next" => html::next,
        "previous" => html::previous,
        "first" => html::first,
        "last" => html::last,
        "get" => html::get,
        "size" => html::size,
        "attr" => html::attr,
        "outer_html" => html::outer_html,
        "remove" => html::remove,
        "select" => html::select,
        "select_first" => html::select_first,
        "text" => html::text,
        "untrimmed_text" => html::untrimmed_text,
        "html" => html::html,
    });
    register!(linker, done, "net", {
        "init" => net::init,
        "send" => net::send,
        "send_all" => net::send_all,
        "set_url" => net::set_url,
        "set_header" => net::set_header,
        "set_body" => net::set_body,
        "set_timeout" => net::set_timeout,
        "data_len" => net::data_len,
        "read_data" => net::read_data,
        "get_image" => net::get_image,
        "get_status_code" => net::get_status_code,
        "get_url" => net::get_url,
        "get_header" => net::get_header,
        "html" => net::html,
        "set_rate_limit" => net::set_rate_limit,
    });

    register!(linker, done, "js", {
        "context_create" => js::context_create,
        "context_eval" => js::context_eval,
        "context_get" => js::context_get,
    });

    // Everything else (web views, canvas, imports from newer aidoku-rs versions) gets a stub that
    // logs and returns an error code, so sources still load and fail only where they use it.
    for imp in module.imports() {
        let (m, n) = (imp.module().to_string(), imp.name().to_string());
        if done.contains(&(m.as_str(), n.as_str())) {
            continue;
        }
        let Some(ty) = imp.ty().func().cloned() else {
            anyhow::bail!("unsupported import {m}::{n}");
        };
        let what = match m.as_str() {
            "js" => "a hidden web page is not supported yet",
            "canvas" => "canvas is not supported yet",
            _ => "not supported by this runtime",
        };
        let label = format!("{m}::{n}: {what}\n");
        linker.func_new(
            &m,
            &n,
            ty.clone(),
            move |mut caller: wasmi::Caller<'_, WasmEnv>, _params: &[Val], results: &mut [Val]| {
                caller.data_mut().write_stdout(&label);
                for (r, t) in results.iter_mut().zip(ty.results()) {
                    *r = match t {
                        wasmi::ValType::I32 => Val::I32(-1),
                        wasmi::ValType::I64 => Val::I64(-1),
                        wasmi::ValType::F32 => Val::F32((-1.0f32).into()),
                        wasmi::ValType::F64 => Val::F64((-1.0f64).into()),
                        _ => return Err(Error::new("unsupported stub result type")),
                    };
                }
                Ok(())
            },
        )?;
    }
    Ok(())
}
