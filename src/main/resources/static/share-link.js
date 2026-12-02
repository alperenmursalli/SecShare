/*
 * Download logic for the server-rendered share page (/s/<token>).
 * Kept in an external file with no inline handlers so the page can ship a strict
 * Content-Security-Policy (script-src 'self') without any 'unsafe-inline'.
 */
(function () {
    'use strict';

    var token = document.body.getAttribute('data-token');
    var needsPassword = document.body.getAttribute('data-needs-password') === 'true';

    var btn = document.getElementById('downloadBtn');
    var pw = document.getElementById('password');
    var msgEl = document.getElementById('msg');

    function showMsg(text, ok) {
        msgEl.textContent = text;
        msgEl.className = 'msg ' + (ok ? 'success' : 'error');
    }

    async function download() {
        var password = pw ? pw.value : '';
        if (needsPassword && !password) {
            return showMsg('Please enter the password.', false);
        }
        btn.disabled = true;
        try {
            var res = await fetch('/api/public/shares/' + encodeURIComponent(token) + '/download', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ password: password })
            });
            if (res.status === 401) { showMsg('Incorrect password.', false); return; }
            if (res.status === 410) { showMsg('This link is no longer available.', false); return; }
            if (res.status === 404) { showMsg('This link does not exist.', false); return; }
            if (!res.ok) { showMsg('Download failed (' + res.status + ').', false); return; }

            var blob = await res.blob();
            var url = URL.createObjectURL(blob);
            var a = document.createElement('a');
            a.href = url;
            a.download = document.getElementById('fileName').textContent;
            document.body.appendChild(a);
            a.click();
            a.remove();
            URL.revokeObjectURL(url);
            showMsg('Download started.', true);
        } catch (e) {
            showMsg('Network error. Please try again.', false);
        } finally {
            btn.disabled = false;
        }
    }

    if (btn) {
        btn.addEventListener('click', download);
    }
    if (pw) {
        pw.addEventListener('keydown', function (e) {
            if (e.key === 'Enter') {
                download();
            }
        });
    }
})();
