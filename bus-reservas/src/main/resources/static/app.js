'use strict';
const $ = id => document.getElementById(id);
const el = (tag, cls, text) => { const n = document.createElement(tag); if (cls) n.className = cls; if (text !== undefined) n.textContent = text; return n; };
const money = n => new Intl.NumberFormat('es-PE',{style:'currency',currency:'PEN'}).format(n);
const dateLabel = d => new Date(d + 'T12:00:00').toLocaleDateString('es-PE',{day:'numeric',month:'short'});
const duration = m => Math.floor(m/60) + ' h' + (m%60 ? ' ' + m%60 + ' min' : '');
const time = t => t.slice(0,5);
let trips = [], companies = [], trip = null, seats = [], selected = null, booking = null;
let busy = false, showSeats = false, selectedService = '', seatRequest = 0, reviewRequest = 0, reviewBusy = false;
const freeSeats = new Map(); // id de salida -> asientos libres (null: no se pudo consultar)
let availabilityRequest = 0;
try { booking = JSON.parse(sessionStorage.getItem('rutabus-reserva-v2') || 'null'); } catch {}
const companyFor = id => companies.find(c => c.id === id);
const ratingText = c => c?.opiniones ? '★ ' + Number(c.promedio).toFixed(1) + ' · ' + c.opiniones + ' opiniones' : 'Aún sin opiniones';

async function api(path, options = {}) {
  const response = await fetch(path,{cache:'no-store',...options,headers:{'Content-Type':'application/json',...(options.headers||{})}});
  const data = await response.json();
  if (!response.ok) { const error = new Error(data.mensaje || 'No pudimos completar la solicitud.'); error.status = response.status; throw error; }
  return data;
}
function message(text, error = false) { $('message').hidden = !text; $('message').textContent = text; $('message').classList.toggle('error',error); }
function saveBooking(value) {
  booking = value;
  if (value) sessionStorage.setItem('rutabus-reserva-v2',JSON.stringify(value));
  else sessionStorage.removeItem('rutabus-reserva-v2');
  $('my-booking').hidden = !value || !['RETENIDA','CONFIRMADA'].includes(value.estado);
  paintMyBooking();
}
/** Estado real de la reserva en la cabecera (antes mostraba un "1" fijo). */
function paintMyBooking() {
  if (!booking) return;
  if (booking.estado === 'CONFIRMADA') { $('my-booking-state').textContent = 'Confirmada'; return; }
  if (booking.estado !== 'RETENIDA') return;
  const seconds = Math.max(0, Math.ceil((Date.parse(booking.venceEn) - Date.now()) / 1000));
  $('my-booking-state').textContent = 'Apartado · ' + Math.floor(seconds/60) + ':' + String(seconds%60).padStart(2,'0');
}
function baseTrips() { return trips.filter(t => t.destino === $('destination').value && t.fecha === $('travel-date').value); }
function filteredTrips() {
  let list = baseTrips().filter(t => (!$('company-filter').value || t.empresaId === $('company-filter').value) && (!selectedService || t.servicio === selectedService));
  const mode = $('sort').value;
  const byPrice = (a,b) => Number(a.precio)-Number(b.precio), byDeparture = (a,b) => a.salida.localeCompare(b.salida);
  return list.sort((a,b) => mode === 'departure' ? byDeparture(a,b) || byPrice(a,b)
    : mode === 'departure-desc' ? byDeparture(b,a) || byPrice(a,b)
    : mode === 'price-desc' ? byPrice(b,a) || byDeparture(a,b)
    : mode === 'duration' ? a.duracionMinutos-b.duracionMinutos || byPrice(a,b)
    : byPrice(a,b) || byDeparture(a,b));
}
function logo(c) { const n = el('span','company-logo',c.iniciales); n.style.background = c.color; return n; }

function renderDestinations() {
  $('destination-chips').replaceChildren();
  for (const d of [...new Set(trips.map(t => t.destino))].sort((a,b)=>a.localeCompare(b,'es'))) {
    const b = el('button','destination-chip' + (d === $('destination').value ? ' active' : ''),d);
    b.type='button'; b.disabled=busy; b.setAttribute('aria-pressed',String(d === $('destination').value));
    b.addEventListener('click',()=>{ $('destination').value=d; applyFilters(); });
    $('destination-chips').append(b);
  }
}
function renderCompanies() {
  $('company-list').replaceChildren();
  const base = baseTrips();
  for (const c of companies) {
    const button = el('button','company-card' + ($('company-filter').value === c.id ? ' active' : ''));
    button.type='button'; button.disabled=busy; button.setAttribute('aria-pressed',String($('company-filter').value === c.id));
    const info=el('span'); info.append(el('strong','',c.nombre),el('small','',ratingText(c)));
    const prices=base.filter(t=>t.empresaId===c.id).map(t=>Number(t.precio));
    const price=el('span','company-price','Desde'); price.append(el('strong','',prices.length ? money(Math.min(...prices)) : '—'));
    button.append(logo(c),info,price);
    button.addEventListener('click',()=>{ $('company-filter').value=c.id; selectedService=''; applyFilters(); });
    $('company-list').append(button);
  }
}
function renderServices() {
  $('service-filters').replaceChildren();
  for (const s of ['', 'Semi cama', 'Cama', 'Suite']) {
    const b=el('button','service-filter' + (selectedService===s?' active':''),s||'Todos los servicios');
    b.type='button'; b.disabled=busy; b.setAttribute('aria-pressed',String(selectedService===s));
    b.addEventListener('click',()=>{selectedService=s;applyFilters();});
    $('service-filters').append(b);
  }
}
function schedulePoint(clock, place, nextDay) {
  const n=el('div','schedule-point'), strong=el('strong','',clock);
  if (nextDay) strong.append(el('span','next-day','+'+nextDay));
  n.append(strong,el('small','',place)); return n;
}
function daysLater(t) { return Math.round((Date.parse(t.llegada.split('T')[0]+'T12:00:00')-Date.parse(t.fecha+'T12:00:00'))/86400000); }
function renderTrips() {
  const list=filteredTrips();
  $('trip-list').replaceChildren(); $('empty-results').hidden=list.length>0;
  $('result-count').textContent=list.length+' salidas a '+$('destination').value;
  for (const t of list) {
    const card=el('article','trip-card'+(trip?.id===t.id?' active':''));
    const content=el('div','trip-content'), c=companyFor(t.empresaId);
    const company=el('div','trip-company'), name=el('div');
    name.append(el('strong','',t.empresa),el('small','',ratingText(c)),el('span','service-pill',t.servicio+' · '+t.capacidad+' asientos'));
    company.append(logo(c),name);
    const schedule=el('div','trip-schedule'), line=el('div','schedule-line');
    line.append(el('span','',duration(t.duracionMinutos)),el('i'),el('span','','Llegada estimada'));
    schedule.append(schedulePoint(time(t.salida),t.origen,0),line,schedulePoint(time(t.llegada.split('T')[1]),t.destino,daysLater(t)));
    const price=el('div','trip-price'); price.append(el('small','','Por pasajero'),el('strong','',money(t.precio)));
    const seatsLeft=el('span','seats-left');seatsLeft.dataset.trip=t.id;price.append(seatsLeft);
    const choose=el('button','primary trip-button',trip?.id===t.id&&showSeats?'Ver mi selección':'Elegir asientos');
    choose.type='button'; choose.dataset.trip=t.id;
    choose.addEventListener('click',()=>selectTrip(t,true)); price.append(choose);
    paintAvailability(t,seatsLeft,choose);
    content.append(company,schedule,price);
    const bottom=el('div','trip-bottom'), preview=el('div','amenity-preview');
    t.comodidades.slice(0,4).forEach(a=>preview.append(el('span','',a)));
    const details=el('details'); details.append(el('summary','','Ver '+t.comodidades.length+' comodidades'),el('p','',t.comodidades.join(' · ')));
    bottom.append(preview,details); card.append(content,bottom); $('trip-list').append(card);
  }
}
/** Muestra los asientos libres de una salida; agotada, solo se puede abrir si es la reserva propia. */
function paintAvailability(t,badge,button) {
  const free=freeSeats.get(t.id), own=booking?.viajeId===t.id;
  badge.className='seats-left';
  if(free===undefined){badge.textContent='Consultando asientos…';badge.classList.add('pending');}
  else if(free===null){badge.textContent='Disponibilidad no disponible';badge.classList.add('pending');}
  else if(free===0){badge.textContent='Agotado';badge.classList.add('none');}
  else if(free<=10){badge.textContent=(free===1?'¡Queda 1 asiento!':'¡Quedan '+free+' asientos!');badge.classList.add('few');}
  else badge.textContent=free+' asientos libres';
  const soldOut=free===0&&!own;
  button.disabled=busy||soldOut;
  if(soldOut)button.textContent='Agotado';
}
/** Consulta los asientos libres de las salidas visibles (pocas: una por empresa y servicio). */
async function loadAvailability() {
  const list=filteredTrips(), request=++availabilityRequest;
  const results=await Promise.allSettled(list.map(t=>api('/api/viajes/'+t.id+'/asientos')));
  if(request!==availabilityRequest)return;
  list.forEach((t,i)=>freeSeats.set(t.id,results[i].status==='fulfilled'?results[i].value.filter(s=>s.estado==='DISPONIBLE').length:null));
  for(const t of list){
    const badge=document.querySelector('.seats-left[data-trip="'+t.id+'"]'),button=document.querySelector('.trip-button[data-trip="'+t.id+'"]');
    if(badge&&button)paintAvailability(t,badge,button);
  }
}
function drawRoute() {
  if (!trip) return;
  $('route-title').textContent=trip.origen+' → '+trip.destino;
  $('route-departure').textContent=time(trip.salida);
  $('route-duration').textContent=duration(trip.duracionMinutos)+' de viaje aprox.';
  $('route-arrival-city').textContent='Llegada a '+trip.destino;
  $('route-arrival').textContent=time(trip.llegada.split('T')[1]);
  $('route-arrival-date').textContent=dateLabel(trip.llegada.split('T')[0])+(daysLater(trip)?' · día siguiente':'');
  const svg=$('route-map'), ns='http://www.w3.org/2000/svg';
  const sn=(name,attrs,text)=>{const n=document.createElementNS(ns,name);for(const [k,v] of Object.entries(attrs))n.setAttribute(k,v);if(text!==undefined)n.textContent=text;return n;};
  svg.replaceChildren(); svg.setAttribute('aria-label','Recorrido referencial de '+trip.origen+' a '+trip.destino);
  for(let x=30;x<600;x+=30) for(let y=25;y<250;y+=25) svg.append(sn('circle',{cx:x,cy:y,r:1,style:'fill:var(--map-dot)'}));
  const points=trip.recorrido;
  let d='M '+points[0].x+' '+points[0].y;
  for(let i=1;i<points.length;i++){const a=points[i-1],b=points[i],dx=(b.x-a.x)*.45;d+=' C '+(a.x+dx)+' '+a.y+', '+(b.x-dx)+' '+b.y+', '+b.x+' '+b.y;}
  svg.append(sn('path',{d,fill:'none',style:'stroke:var(--map-halo)','stroke-width':18,'stroke-linecap':'round'}));
  svg.append(sn('path',{d,fill:'none',style:'stroke:var(--blue)','stroke-width':3.5,'stroke-linecap':'round',class:'route-path',id:'active-route-path'}));
  points.forEach((p,i)=>{
    const endpoint=i===0||i===points.length-1;
    svg.append(sn('circle',{cx:p.x,cy:p.y,r:endpoint?10:6,style:endpoint?'fill:var(--accent);stroke:var(--surface)':'fill:var(--surface);stroke:var(--blue)','stroke-width':3}));
    svg.append(sn('text',{x:p.x,y:p.y+(i%2===0?29:-20),'text-anchor':'middle',style:endpoint?'fill:var(--ink)':'fill:var(--muted)','font-size':endpoint?12:10,'font-weight':endpoint?700:500},p.nombre));
  });
}
function applyFilters() {
  if (busy) return;
  seatRequest++;
  const list=filteredTrips();
  trip=list.find(t=>t.id===trip?.id)||list[0]||null; selected=null; seats=[];
  renderDestinations();renderCompanies();renderServices();renderTrips();loadAvailability();
  if (trip) {drawRoute();renderSummary();if(showSeats)refreshSeats();syncReviewCompany(trip.empresaId);}
  $('asientos').hidden=!trip||!showSeats;
}
async function selectTrip(value,scroll) {
  if(busy)return;
  trip=value;selected=null;seats=[];showSeats=true;seatRequest++;
  $('asientos').hidden=false;renderTrips();drawRoute();renderSummary();syncReviewCompany(value.empresaId);
  await refreshSeats();
  if(scroll)$('asientos').scrollIntoView({behavior:'smooth',block:'start'});
}
/** Segundos que le quedan a la reserva apartada de esta pestaña. */
const secondsLeft = () => Math.max(0, Math.ceil((Date.parse(booking.venceEn) - Date.now()) / 1000));
const clock = s => Math.floor(s/60) + ':' + String(s%60).padStart(2,'0');
const holdTooltip = () => { const s = secondsLeft(); return 'Apartado por ti · ' + (s ? 'vence en ' + clock(s) : 'comprobando…'); };
const SEAT_LABEL = {free:'disponible',selected:'tu selección',mine:'apartado por ti',held:'apartado por otro',sold:'vendido'};
/** Un solo estado visible por asiento (antes "selected" y "mine" tapaban al amarillo de "held"). */
function seatState(seat) {
  if (seat.estado === 'RETENIDO') return booking?.viajeId===trip.id&&booking.asiento===seat.numero&&booking.estado==='RETENIDA' ? 'mine' : 'held';
  if (seat.estado === 'VENDIDO') return 'sold';
  return selected === seat.numero ? 'selected' : 'free';
}
function renderSeats() {
  $('seat-grid').replaceChildren();
  if(!trip)return;
  $('seat-grid').style.gridTemplateColumns=trip.columnas===4?'44px 44px 26px 44px 44px':'44px 44px 26px 44px';
  $('seat-service').textContent=trip.empresa+' · '+trip.servicio+' · '+trip.capacidad+' asientos';
  for(const seat of seats){
    const state=seatState(seat);
    const b=el('button','seat '+state,String(seat.numero));
    const col=(seat.numero-1)%trip.columnas;
    b.style.gridColumn=String(col+(col>=2?2:1));b.type='button';
    b.setAttribute('aria-label','Asiento '+seat.numero+', '+SEAT_LABEL[state]);
    b.setAttribute('aria-pressed',String(state==='selected'));
    // El asiento propio no se deshabilita: así recibe el foco y muestra el tooltip con el tiempo restante.
    if(state==='mine'){b.setAttribute('aria-disabled','true');b.title=holdTooltip();$('seat-grid').append(b);continue;}
    b.disabled=busy||seat.estado!=='DISPONIBLE';
    b.addEventListener('click',()=>{selected=seat.numero;renderSeats();renderSummary();message('');});
    $('seat-grid').append(b);
  }
  $('available').textContent=seats.filter(s=>s.estado==='DISPONIBLE').length+' disponibles';
}
function renderSummary() {
  if(!trip)return;
  $('summary-company').textContent=trip.empresa;$('summary-service').textContent=trip.servicio+' · '+trip.capacidad+' asientos';
  $('summary-route').textContent=trip.origen+' → '+trip.destino;
  $('summary-departure').textContent='Salida: '+dateLabel(trip.fecha)+' · '+time(trip.salida);
  $('summary-arrival').textContent='Llegada estimada: '+dateLabel(trip.llegada.split('T')[0])+' · '+time(trip.llegada.split('T')[1]);
  $('price').textContent=money(trip.precio);$('selected-seat').textContent=selected?String(selected).padStart(2,'0'):'Por elegir';
  const held=booking?.estado==='RETENIDA';
  $('hold-button').disabled=busy||!selected||held;
  $('hold-button').textContent=busy?'Procesando…':held?'Tienes una reserva en curso':selected?'Apartar asiento '+selected:'Selecciona un asiento';
  $('reservation').hidden=!booking;
  if(!booking)return;
  $('booking-status').textContent={RETENIDA:'APARTADO',CONFIRMADA:'CONFIRMADA',CANCELADA:'CANCELADA',EXPIRADA:'VENCIDA'}[booking.estado]||booking.estado;
  $('booking-heading').textContent={RETENIDA:'Tu lugar te está esperando',CONFIRMADA:'¡Buen viaje!',CANCELADA:'Asiento liberado',EXPIRADA:'El tiempo de reserva terminó'}[booking.estado];
  const t=trips.find(t=>t.id===booking.viajeId);
  $('booking-detail').textContent=booking.cliente+' · Asiento '+booking.asiento+(t?' · '+t.empresa+' · '+t.origen+' → '+t.destino:'');
  $('booking-code').textContent='Código de reserva: '+booking.id;
  $('confirm-button').hidden=$('cancel-button').hidden=!held;
  $('voucher-button').hidden=booking.estado!=='CONFIRMADA';
  $('confirm-button').disabled=$('cancel-button').disabled=busy;countdown();
}
function countdown(){
  paintMyBooking();
  if(!booking||booking.estado!=='RETENIDA'){$('countdown').textContent='';return;}
  const seconds=secondsLeft();
  $('countdown').textContent=seconds?clock(seconds)+' para confirmar':'Comprobando disponibilidad…';
  const own=document.querySelector('.seat.mine');if(own)own.title=holdTooltip();
}
async function refreshSeats(){
  if(!trip||!showSeats)return;
  const id=trip.id,request=++seatRequest;
  try{
    const [data,newBooking]=await Promise.all([api('/api/viajes/'+id+'/asientos'),booking?api('/api/reservas/'+booking.id).catch(e=>{if(e.status===404)return null;throw e;}):Promise.resolve(null)]);
    if(request!==seatRequest||trip.id!==id)return;
    seats=data;if(booking)saveBooking(newBooking);
    if(selected&&!seats.some(s=>s.numero===selected&&s.estado==='DISPONIBLE'))selected=null;
    renderSeats();renderSummary();
  }catch(error){if(request===seatRequest)message('No pudimos actualizar la disponibilidad. Intenta nuevamente.',true);}
}
function setBusy(value){
  busy=value;
  for(const n of document.querySelectorAll('#destination,#travel-date,#company-filter,#sort,.destination-chip,.company-card,.service-filter,.trip-button,.search-button,#all-companies'))n.disabled=value;
  renderSeats();renderSummary();
}
async function action(work){
  if(busy)return;
  seatRequest++;setBusy(true);
  try{await work();}catch(error){message(error.message,true);}
  finally{setBusy(false);await refreshSeats();loadAvailability();}
}
$('booking-form').addEventListener('submit',e=>{
  e.preventDefault();const currentTrip=trip,seat=selected;
  if(!seat||!currentTrip||booking?.estado==='RETENIDA')return;
  action(async()=>{
    saveBooking(await api('/api/reservas',{method:'POST',body:JSON.stringify({viajeId:currentTrip.id,asiento:seat,cliente:$('passenger').value.trim()})}));
    selected=null;message('Tu asiento está apartado. Confirma antes de que termine el tiempo.');
  });
});
$('confirm-button').addEventListener('click',()=>action(async()=>{
  saveBooking(await api('/api/reservas/'+booking.id+'/confirmacion',{method:'POST'}));message('Tu reserva está confirmada. Puedes ver e imprimir tu comprobante. ¡Que tengas un excelente viaje!');
}));
$('cancel-button').addEventListener('click',()=>action(async()=>{
  saveBooking(await api('/api/reservas/'+booking.id,{method:'DELETE'}));message('Asiento liberado. Puedes elegir otro cuando quieras.');
}));
$('my-booking').addEventListener('click',()=>{
  if(!booking||busy)return;const t=trips.find(t=>t.id===booking.viajeId);if(!t)return;
  $('destination').value=t.destino;$('travel-date').value=t.fecha;$('company-filter').value=t.empresaId;selectedService=t.servicio;trip=t;applyFilters();selectTrip(t,true);
});
/** Comprobante imprimible de una reserva confirmada (no es una boleta de venta). */
function openVoucher(){
  if(booking?.estado!=='CONFIRMADA')return;
  const t=trips.find(t=>t.id===booking.viajeId), set=(id,text)=>{$(id).textContent=text;};
  const longDate=d=>new Date(d+'T12:00:00').toLocaleDateString('es-PE',{weekday:'long',day:'numeric',month:'long',year:'numeric'});
  set('v-code',booking.id);set('v-passenger',booking.cliente);
  set('v-route',t?t.origen+' → '+t.destino:booking.viajeId);
  set('v-date',t?longDate(t.fecha):'—');set('v-time',t?time(t.salida):'—');
  set('v-arrival',t?dateLabel(t.llegada.split('T')[0])+' · '+time(t.llegada.split('T')[1]):'—');
  set('v-company',t?t.empresa:'—');set('v-service',t?t.servicio:'—');
  set('v-seat',String(booking.asiento).padStart(2,'0'));set('v-price',t?money(t.precio):'—');
  set('v-state','Confirmada');set('v-issued',new Date().toLocaleString('es-PE',{dateStyle:'medium',timeStyle:'short'}));
  $('comprobante').showModal();
}
$('voucher-button').addEventListener('click',openVoucher);
$('voucher-close').addEventListener('click',()=>$('comprobante').close());
$('voucher-print').addEventListener('click',()=>{
  // El titulo de la pagina es el nombre sugerido del PDF.
  const title=document.title;document.title='Comprobante RutaBus '+booking.id.slice(0,8).toUpperCase();
  window.addEventListener('afterprint',()=>{document.title=title;},{once:true});
  window.print();
});
$('destination').addEventListener('change',applyFilters);
$('travel-date').addEventListener('change',applyFilters);
$('company-filter').addEventListener('change',()=>{selectedService='';applyFilters();});
$('sort').addEventListener('change',()=>{renderTrips();loadAvailability();});
$('all-companies').addEventListener('click',()=>{$('company-filter').value='';selectedService='';applyFilters();});
$('search-form').addEventListener('submit',e=>{e.preventDefault();applyFilters();$('salidas').scrollIntoView({behavior:'smooth',block:'start'});});

function syncReviewCompany(id){
  if($('review-company').value===id)return;
  $('review-company').value=id;$('review-form').reset();$('review-message').textContent='';
  updateStars();loadReviews();
}
function updateStars(){const checked=document.querySelector('input[name="stars"]:checked');const value=checked?Number(checked.value):0;for(const input of document.querySelectorAll('input[name="stars"]'))input.parentElement.classList.toggle('lit',Number(input.value)<=value);}
$('rating-options').addEventListener('change',updateStars);
$('review-company').addEventListener('change',()=>{$('review-form').reset();updateStars();$('review-message').textContent='';loadReviews();});
function renderReviews(data){
  $('rating-average').textContent=data.total?Number(data.promedio).toFixed(1):'—';
  $('rating-total').textContent=data.total?data.total+' '+(data.total===1?'opinión':'opiniones'):'Aún sin opiniones';
  $('rating-bars').replaceChildren();
  for(let stars=5;stars>=1;stars--){
    const count=data.distribucion[stars]||0,percent=data.total?Math.round(count/data.total*100):0;
    const row=el('div','rating-bar'),track=el('div','bar-track'),fill=el('div','bar-fill');
    fill.style.width=percent+'%';track.append(fill);row.append(el('span','',stars+' ★'),track,el('span','',percent+'%'));$('rating-bars').append(row);
  }
  $('review-list').replaceChildren();
  if(!data.opiniones.length)$('review-list').append(el('p','review-empty','Aún no hay opiniones. Comparte la primera experiencia.'));
  for(const review of data.opiniones){
    const item=el('article','review-item'),heading=el('div');heading.append(el('strong','',review.autor),el('small','',new Date(review.fecha).toLocaleDateString('es-PE')));
    item.append(heading,el('p','review-stars','★'.repeat(review.estrellas)+'☆'.repeat(5-review.estrellas)));
    if(review.comentario)item.append(el('p','',review.comentario));$('review-list').append(item);
  }
}
async function loadReviews(){
  const id=$('review-company').value;if(!id)return;
  const request=++reviewRequest;
  try{const data=await api('/api/empresas/'+id+'/opiniones');if(request===reviewRequest)renderReviews(data);}
  catch(error){if(request===reviewRequest)$('review-list').replaceChildren(el('p','review-empty','No pudimos cargar las opiniones. Intenta nuevamente.'));}
}
function browserId(){
  let id=localStorage.getItem('rutabus-cliente');
  if(!id){const bytes=crypto.getRandomValues(new Uint8Array(16));bytes[6]=(bytes[6]&15)|64;bytes[8]=(bytes[8]&63)|128;const h=[...bytes].map(b=>b.toString(16).padStart(2,'0')).join('');id=h.slice(0,8)+'-'+h.slice(8,12)+'-'+h.slice(12,16)+'-'+h.slice(16,20)+'-'+h.slice(20);localStorage.setItem('rutabus-cliente',id);}
  return id;
}
$('review-form').addEventListener('submit',async e=>{
  e.preventDefault();if(reviewBusy)return;
  const stars=document.querySelector('input[name="stars"]:checked');if(!stars)return;
  const company=$('review-company').value;
  reviewBusy=true;$('review-submit').disabled=true;$('review-company').disabled=true;$('review-message').textContent='';
  try{
    const data=await api('/api/empresas/'+company+'/opiniones',{method:'POST',body:JSON.stringify({clienteId:browserId(),autor:$('review-name').value.trim(),estrellas:Number(stars.value),comentario:$('review-comment').value.trim()})});
    if($('review-company').value===company)renderReviews(data);
    companies=await api('/api/empresas');renderCompanies();renderTrips();
    $('review-message').className='';$('review-message').textContent='Tu opinión fue guardada. Puedes actualizarla cuando quieras.';
  }catch(error){$('review-message').className='error';$('review-message').textContent=error.message;}
  finally{reviewBusy=false;$('review-submit').disabled=false;$('review-company').disabled=false;}
});
async function init(){
  try{
    [trips,companies]=await Promise.all([api('/api/viajes'),api('/api/empresas')]);
    for(const dest of [...new Set(trips.map(t=>t.destino))].sort((a,b)=>a.localeCompare(b,'es'))){const option=el('option','',dest);option.value=dest;$('destination').append(option);}
    for(const c of companies){for(const target of ['company-filter','review-company']){const option=el('option','',c.nombre);option.value=c.id;$(target).append(option);}}
    const dates=[...new Set(trips.map(t=>t.fecha))].sort(),savedTrip=trips.find(t=>t.id===booking?.viajeId);
    $('travel-date').min=dates[0];$('travel-date').max=dates[dates.length-1];$('travel-date').value=savedTrip?.fecha||dates[0];
    $('destination').value=savedTrip?.destino||'Cajamarca';
    $('review-company').value=companies[0].id;
    if(savedTrip){trip=savedTrip;$('company-filter').value=savedTrip.empresaId;selectedService=savedTrip.servicio;showSeats=true;}
    else if(booking)saveBooking(null);
    applyFilters();saveBooking(booking);await loadReviews();
  }catch(error){message('No pudimos cargar los viajes. Comprueba la conexión y vuelve a cargar la página.',true);}
}
init();
setInterval(()=>{if(!busy)refreshSeats();},2000);
setInterval(countdown,1000);
setInterval(()=>{if(!busy&&trips.length)loadAvailability();},10000);
setInterval(async()=>{if(!reviewBusy&&companies.length){try{companies=await api('/api/empresas');renderCompanies();await loadReviews();}catch{}}},10000);
