use crate::runtime::{Mem, Ptr, WasmEnv};
use wasmi::Caller;

pub fn abort(mut env: Caller<'_, WasmEnv>) {
    env.data_mut().write_stdout("error: abort called.\n");
}

pub fn print(mut env: Caller<'_, WasmEnv>, ptr: Ptr, len: u32) {
    let Ok(str) = env.read_string(ptr, len) else {
        env.data_mut()
            .write_stdout("error: failed to read string for printing.\n");
        return;
    };
    env.data_mut().write_stdout(&str);
    env.data_mut().write_stdout("\n");
}

pub fn sleep(_env: Caller<'_, WasmEnv>, seconds: i32) {
    std::thread::sleep(std::time::Duration::from_secs(seconds.clamp(0, 10) as u64));
}

pub fn send_partial_result(_env: Caller<'_, WasmEnv>, _value: i32) {
    // leaving this function unimplemented for now since the test runner doesn't use partial results
}
