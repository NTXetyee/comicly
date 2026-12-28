use crate::runtime::js::JsContext;
use crate::runtime::store::StoreItem;
use crate::runtime::{FFIResult, Mem, Ptr, Rid, WasmEnv};
use wasmi::Caller;

enum Result {
    #[allow(clippy::enum_variant_names)]
    MissingResult,
    InvalidContext,
    InvalidString,
}

impl From<Result> for i32 {
    fn from(result: Result) -> Self {
        match result {
            Result::MissingResult => -1,
            Result::InvalidContext => -2,
            Result::InvalidString => -3,
        }
    }
}

pub fn context_create(mut env: Caller<'_, WasmEnv>) -> Rid {
    match JsContext::new() {
        Some(c) => env.data_mut().store.store(StoreItem::JsContext(c)),
        None => Result::InvalidContext.into(),
    }
}

pub fn context_eval(env: Caller<'_, WasmEnv>, context: Rid, ptr: Ptr, len: u32) -> FFIResult {
    run(env, context, ptr, len, JsContext::eval)
}

pub fn context_get(env: Caller<'_, WasmEnv>, context: Rid, ptr: Ptr, len: u32) -> FFIResult {
    run(env, context, ptr, len, JsContext::get)
}

fn run(
    mut env: Caller<'_, WasmEnv>,
    context: Rid,
    ptr: Ptr,
    len: u32,
    what: fn(&JsContext, String) -> std::result::Result<String, String>,
) -> FFIResult {
    let Ok(text) = env.read_string(ptr, len) else {
        return Result::InvalidString.into();
    };
    let Some(StoreItem::JsContext(c)) = env.data().store.get(context) else {
        return Result::InvalidContext.into();
    };
    match what(c, text) {
        Ok(s) => env.data_mut().store.store(StoreItem::String(s)),
        Err(e) => {
            env.data_mut().write_stdout(&format!("JavaScript: {e}\n"));
            Result::MissingResult.into()
        }
    }
}
