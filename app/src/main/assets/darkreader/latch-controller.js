// Latch controls this bundled copy through GeckoView's extension message port.
(() => {
    let attempts = 0;
    const connect = () => {
        let port;
        try {
            port = browser.runtime.connect({name: "latch-darkreader"});
        } catch (_) {
            if (attempts++ < 60) setTimeout(connect, 1000);
            return;
        }
        port.onMessage.addListener((message) => {
            if (message?.type === "appearance") {
                browser.runtime.sendMessage({type: "latch-appearance", mode: message.mode});
            }
        });
        port.onDisconnect.addListener(() => {
            if (attempts++ < 60) setTimeout(connect, 1000);
        });
    };
    connect();
})();
