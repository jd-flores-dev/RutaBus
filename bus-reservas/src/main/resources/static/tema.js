/* RutaBus - tema visual (claro, oscuro, alto contraste), compartido por el portal y el laboratorio.
 * Se carga sin defer en <head>: aplica el tema antes de pintar la pagina (sin destello).
 * Mientras el usuario no elija, sigue la preferencia del sistema; su eleccion se guarda en localStorage. */
(function () {
  'use strict';
  var CLAVE = 'rutabus-tema';
  var TEMAS = ['claro', 'oscuro', 'alto-contraste'];
  var raiz = document.documentElement;

  function consulta(q) { return window.matchMedia ? window.matchMedia(q) : { matches: false }; }
  function delSistema() {
    if (consulta('(prefers-contrast: more)').matches) return 'alto-contraste';
    return consulta('(prefers-color-scheme: dark)').matches ? 'oscuro' : 'claro';
  }
  function guardado() {
    try { var t = localStorage.getItem(CLAVE); return TEMAS.indexOf(t) >= 0 ? t : null; } catch (e) { return null; }
  }
  function aplicar(tema) {
    raiz.setAttribute('data-tema', tema);
    var selector = document.getElementById('selector-tema');
    if (selector) selector.value = tema;
  }

  aplicar(guardado() || delSistema());

  // Si el usuario no eligio, acompana los cambios del sistema (p. ej. modo oscuro automatico).
  ['(prefers-color-scheme: dark)', '(prefers-contrast: more)'].forEach(function (q) {
    var m = consulta(q);
    if (m.addEventListener) m.addEventListener('change', function () { if (!guardado()) aplicar(delSistema()); });
  });

  document.addEventListener('DOMContentLoaded', function () {
    var selector = document.getElementById('selector-tema');
    if (!selector) return;
    selector.value = raiz.getAttribute('data-tema');
    selector.addEventListener('change', function () {
      if (TEMAS.indexOf(selector.value) < 0) return;
      try { localStorage.setItem(CLAVE, selector.value); } catch (e) { /* sin almacenamiento: solo esta visita */ }
      aplicar(selector.value);
    });
  });
})();
