//! JavaScript for sources (`js::context_*`): a bare engine (QuickJS) without a page, network or timers, as the
//! JSContext they were written for. Each context has a thread of its own, because scripts recurse deeper than the
//! stacks of the threads the apps call from, and ends with it.

use rquickjs::{context::EvalOptions, CatchResultExt, Coerced, Context, Ctx, FromJs, Runtime};
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// Three quarters of it are the engine's limit: a script that recurses forever gets an error and nothing overflows.
const STACK: usize = 8 * 1024 * 1024;
/// What a context may hold; past it scripts get an error. Phones have to live with it.
const MEMORY: usize = 256 * 1024 * 1024;
/// A script that runs longer is stopped.
const LONGEST: Duration = Duration::from_secs(30);

type Answer = Result<String, String>;

enum Ask {
    Eval(String),
    Get(String),
}

pub struct JsContext {
    ask: Sender<(Ask, Sender<Answer>)>,
}

impl JsContext {
    /// None when the system has no thread or memory left for it.
    pub fn new() -> Option<Self> {
        Self::with_limit(LONGEST)
    }

    fn with_limit(longest: Duration) -> Option<Self> {
        let (ask, asked) = channel::<(Ask, Sender<Answer>)>();
        let (ready, started) = channel();
        std::thread::Builder::new()
            .name("source-js".into())
            .stack_size(STACK)
            .spawn(move || {
                let engine = Engine::new(longest);
                let _ = ready.send(engine.is_ok());
                let Ok(engine) = engine else { return };
                // Until the source lets go of the context.
                for (what, answer) in asked {
                    let _ = answer.send(engine.answer(what));
                }
            })
            .ok()?;
        started.recv().ok()?.then_some(Self { ask })
    }

    /// Runs a script and gives its value as a string; an error is what JavaScript threw.
    pub fn eval(&self, script: String) -> Answer {
        self.ask(Ask::Eval(script))
    }

    /// A global variable as a string ("undefined" when there is none).
    pub fn get(&self, name: String) -> Answer {
        self.ask(Ask::Get(name))
    }

    fn ask(&self, what: Ask) -> Answer {
        let (answer, answered) = channel();
        let gone = || "the JavaScript engine stopped".to_string();
        self.ask.send((what, answer)).map_err(|_| gone())?;
        answered.recv().map_err(|_| gone())?
    }
}

struct Engine {
    context: Context,
    longest: Duration,
    /// When the running script is stopped.
    until: Arc<Mutex<Instant>>,
}

impl Engine {
    fn new(longest: Duration) -> rquickjs::Result<Self> {
        let runtime = Runtime::new()?;
        runtime.set_max_stack_size(STACK / 4 * 3);
        runtime.set_memory_limit(MEMORY);
        let until = Arc::new(Mutex::new(Instant::now()));
        let limit = until.clone();
        runtime.set_interrupt_handler(Some(Box::new(move || {
            Instant::now() > *limit.lock().unwrap()
        })));
        Ok(Self {
            context: Context::full(&runtime)?,
            longest,
            until,
        })
    }

    fn answer(&self, what: Ask) -> Answer {
        *self.until.lock().unwrap() = Instant::now() + self.longest;
        self.context.with(|js| {
            let answer = match what {
                Ask::Eval(script) => {
                    let mut options = EvalOptions::default();
                    options.strict = false;
                    text(&js, js.eval_with_options(script, options))
                }
                Ask::Get(name) => text(&js, js.globals().get(name)),
            };
            // What the script left to do (its promises) runs before the next call, as JavaScriptCore does it. A
            // promise that fails has nobody to tell here; the source sees that its result isn't there.
            while js.drain_jobs().is_err() && Instant::now() < *self.until.lock().unwrap() {
                let _ = js.catch();
            }
            answer
        })
    }
}

fn text<'js>(js: &Ctx<'js>, value: rquickjs::Result<rquickjs::Value<'js>>) -> Answer {
    value
        .and_then(|v| Coerced::<String>::from_js(js, v))
        .map(|s| s.0)
        .catch(js)
        .map_err(|e| e.to_string().trim().to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn eval(js: &JsContext, script: &str) -> Answer {
        js.eval(script.into())
    }

    #[test]
    fn a_script_gives_its_value_as_text() {
        let js = JsContext::new().unwrap();
        assert_eq!(eval(&js, "1 + 1").unwrap(), "2");
        assert_eq!(eval(&js, "'a' + 'ğ' + '漫画'").unwrap(), "ağ漫画");
        assert_eq!(
            eval(&js, "JSON.stringify([...'abc'].reverse())").unwrap(),
            r#"["c","b","a"]"#
        );
        assert_eq!(eval(&js, "undefined").unwrap(), "undefined");
        assert_eq!(eval(&js, "null").unwrap(), "null");
    }

    #[test]
    fn what_a_script_defines_stays_for_the_next() {
        let js = JsContext::new().unwrap();
        eval(&js, "var key = 'k1'; function twice(x) { return x + x }").unwrap();
        assert_eq!(eval(&js, "twice(key)").unwrap(), "k1k1");
        assert_eq!(js.get("key".into()).unwrap(), "k1");
        assert_eq!(js.get("nothing".into()).unwrap(), "undefined");
        // Sloppy mode, as in a page: old site scripts assign without declaring.
        assert_eq!(eval(&js, "loose = 3; loose").unwrap(), "3");
        assert_eq!(
            JsContext::new().unwrap().get("key".into()).unwrap(),
            "undefined"
        );
    }

    #[test]
    fn promises_go_on_between_calls() {
        let js = JsContext::new().unwrap();
        eval(&js, "var out = 'waiting'; var go; new Promise(r => go = r).then(async v => { await null; out = v }); 0").unwrap();
        assert_eq!(js.get("out".into()).unwrap(), "waiting");
        eval(&js, "go('done'); 0").unwrap();
        assert_eq!(js.get("out".into()).unwrap(), "done");
        // One that fails doesn't stop the others.
        eval(&js, "Promise.reject(new Error('no')); Promise.resolve().then(() => { throw 1 }); Promise.resolve().then(() => out = 'after'); 0").unwrap();
        assert_eq!(js.get("out".into()).unwrap(), "after");
    }

    #[test]
    fn errors_say_what_javascript_said_and_the_context_goes_on() {
        let js = JsContext::new().unwrap();
        assert!(eval(&js, "missing()")
            .unwrap_err()
            .contains("missing is not defined"));
        assert!(!eval(&js, "var = 1").unwrap_err().is_empty());
        assert!(eval(&js, "throw 'plain'").unwrap_err().contains("plain"));
        assert!(eval(&js, "Symbol()").is_err()); // has no text
        assert_eq!(eval(&js, "2").unwrap(), "2");
    }

    #[test]
    fn it_has_no_way_out() {
        let js = JsContext::new().unwrap();
        for name in [
            "fetch",
            "XMLHttpRequest",
            "require",
            "process",
            "setTimeout",
            "document",
            "std",
            "os",
        ] {
            assert_eq!(
                eval(&js, &format!("typeof {name}")).unwrap(),
                "undefined",
                "{name}"
            );
        }
        assert!(eval(&js, "import('fs').then(() => 0, e => { throw e }); 0").is_ok());
    }

    #[test]
    fn runaway_scripts_are_stopped() {
        let js = JsContext::with_limit(Duration::from_millis(200)).unwrap();
        let start = Instant::now();
        assert!(eval(&js, "while (true) {}").is_err());
        assert!(eval(&js, "try { while (true) {} } catch (e) { 1 }").is_err());
        // Promises that never stop either.
        let _ = eval(&js, "(function f() { Promise.resolve().then(f) })(); 0");
        assert!(
            start.elapsed() < Duration::from_secs(5),
            "{:?}",
            start.elapsed()
        );
        assert_eq!(eval(&js, "3").unwrap(), "3");
    }

    #[test]
    fn deep_recursion_and_too_much_memory_are_errors() {
        let js = JsContext::new().unwrap();
        assert!(eval(&js, "(function f(n) { return f(n + 1) + 1 })(0)").is_err());
        assert!(eval(
            &js,
            "var a = []; while (true) a.push('x'.repeat(1 << 20) + a.length)"
        )
        .is_err());
        assert_eq!(eval(&js, "a = null; 4").unwrap(), "4");
        // Minified code nests deeply and must still load.
        let nested = format!("{}1{}", "(".repeat(500), ")".repeat(500));
        assert_eq!(eval(&js, &nested).unwrap(), "1");
    }
}
