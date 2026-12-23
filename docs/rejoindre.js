'use strict';

/* The code stays after the #: browsers never send that part to the website. */
function show() {
  const code = location.hash.slice(1).toUpperCase();
  const valid = /^[A-Z0-9]{6}$/.test(code);
  document.querySelector('#with-code').hidden = !valid;
  document.querySelector('#without-code').hidden = valid;
  if (!valid) return;
  document.querySelector('#code').textContent = code;
  document.querySelector('#open').href = `photoroulette://rejoindre/${code}`;
}

addEventListener('hashchange', show);
show();
