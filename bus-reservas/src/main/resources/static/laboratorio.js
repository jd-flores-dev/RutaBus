'use strict';
const byId = id => document.getElementById(id);
const experimentButtons = [...document.querySelectorAll('[data-experiment]')];
const resultsHistory = [];
let experimentBusy = false, refreshing = false;
const labels = {
 compradores:'Compradores',aceptadasVulnerable:'Aceptadas · vulnerable',aceptadasProtegida:'Aceptadas · protegida',conflictosProtegida:'Conflictos esperados',intercaladoForzado:'Intercalado coordinado',
 deadlockDetectado:'Deadlock detectado',hilosEnCiclo:'Hilos en espera circular',hilosLiberados:'Trabajadores liberados',operacionesCorregidas:'Operaciones corregidas',limiteEsperaMs:'Espera máxima por lock (ms)',
 tareasPorModo:'Tareas por modo',trabajadores:'Trabajadores del pool',demoraPorTareaMs:'Espera artificial por tarea (ms)',secuencialMs:'Tiempo secuencial (ms)',concurrenteMs:'Tiempo con pool (ms)',aceleracionObservada:'Relación de tiempos observada',picoConcurrente:'Pico de tareas en el pool',
 clientes:'Clientes',permisos:'Puestos disponibles',atendidos:'Clientes atendidos',picoActivo:'Pico de atenciones',permisosAlFinal:'Permisos devueltos',
 pasajeros:'Pasajeros',etapas:'Etapas',validaciones:'Validaciones terminadas',barrerasAbiertas:'Ciclos de barrera',
 solicitudes:'Solicitudes producidas',consumidores:'Consumidores',capacidad:'Capacidad del búfer',procesadas:'Solicitudes procesadas',sinDuplicados:'Sin trabajos duplicados',picoColaObservado:'Pico observado en cola',pendientesAlFinal:'Trabajos pendientes'
};
function node(tag,text,className){const n=document.createElement(tag);if(text!==undefined)n.textContent=text;if(className)n.className=className;return n;}
function format(value){return typeof value==='boolean'?(value?'Sí':'No'):typeof value==='number'?value.toLocaleString('es-PE',{maximumFractionDigits:2}):String(value);}
function status(text,error=false){byId('experiment-status').textContent=text;byId('experiment-status').classList.toggle('error',error);}
function toggleButtons(){for(const b of experimentButtons)b.disabled=experimentBusy;byId('run-all').disabled=experimentBusy;byId('download-results').disabled=experimentBusy||resultsHistory.length===0;byId('clear-results').disabled=experimentBusy;}
function renderResult(data){
 byId('result-panel').hidden=false;byId('result-title').textContent=data.titulo;byId('result-mechanism').textContent=data.mecanismo;byId('result-summary').textContent=data.resumen;
 byId('result-meta').textContent='Versión '+data.version+' · '+new Date(data.fecha).toLocaleString('es-PE')+' · '+format(data.duracionMs)+' ms · ID '+data.id;
 const verdict=byId('result-verdict');verdict.textContent=data.correcto?'Resultado esperado verificado':'Revisar resultado';verdict.classList.toggle('failed',!data.correcto);
 const metrics=byId('result-metrics');metrics.replaceChildren();
 for(const [key,value] of Object.entries(data.metricas)){const item=node('div');item.append(node('dt',labels[key]||key),node('dd',format(value)));metrics.append(item);}
 const timing=byId('timing-comparison');timing.replaceChildren();timing.hidden=data.escenario!=='pool';
 if(!timing.hidden){const maximum=Math.max(data.metricas.secuencialMs,data.metricas.concurrenteMs,1);for(const [name,key] of [['Secuencial','secuencialMs'],['Pool de 3','concurrenteMs']]){const row=node('div',undefined,'timing-row'),track=node('div',undefined,'timing-track'),fill=node('div',undefined,'timing-fill');fill.style.width=Math.max(1,data.metricas[key]/maximum*100)+'%';track.append(fill);row.append(node('span',name),track,node('strong',format(data.metricas[key])+' ms'));timing.append(row);}}
 const sources=byId('result-sources');sources.replaceChildren();for(const source of data.codigo){const li=node('li');li.append(node('code',source.archivo),node('div','Buscar: '+source.buscar));sources.append(li);}
 const events=byId('experiment-events');events.replaceChildren();
 for(const event of data.eventos){const row=node('tr');if(['DOBLE_ACEPTACION','DEADLOCK_DETECTADO','BARRERA_ABIERTA','COLA_LLENA'].includes(event.accion))row.classList.add('notable');const detail=node('td');detail.append(node('strong',event.accion),node('span',event.detalle));row.append(node('td',event.orden),node('td',format(event.ms)),node('td',event.fase),node('td',event.hilo),detail);events.append(row);}
}
function renderHistory(){
 byId('history-panel').hidden=resultsHistory.length===0;const list=byId('history-list');list.replaceChildren();
 for(const [index,result] of resultsHistory.entries()){const button=node('button',(index+1)+'. '+result.titulo+(result.correcto?' ✓':' · Revisar'),'history-item');button.type='button';button.classList.toggle('failed',!result.correcto);button.addEventListener('click',()=>renderResult(result));list.prepend(button);}
}
async function run(ids){
 if(experimentBusy)return;experimentBusy=true;toggleButtons();let successes=0;
 try{
  for(const [index,id] of ids.entries()){
   const button=experimentButtons.find(b=>b.dataset.experiment===id);status('Ejecutando '+(index+1)+' de '+ids.length+': '+button.closest('article').querySelector('h2').textContent+'…');
   const response=await fetch('/api/laboratorio/'+id,{method:'POST',headers:{'Accept':'application/json'}});
   const data=await response.json();if(!response.ok)throw new Error(data.mensaje||'El servidor no pudo completar la demostración.');
   resultsHistory.push(data);if(resultsHistory.length>30)resultsHistory.shift();renderResult(data);renderHistory();if(data.correcto)successes++;
  }
  status('Finalizado: '+successes+' de '+ids.length+' demostraciones con el resultado esperado.',successes!==ids.length);
 }catch(error){status(error.message||'No se pudo conectar con el servidor.',true);}
 finally{experimentBusy=false;toggleButtons();}
}
for(const button of experimentButtons)button.addEventListener('click',()=>run([button.dataset.experiment]));
byId('run-all').addEventListener('click',()=>run(experimentButtons.map(b=>b.dataset.experiment)));
byId('clear-results').addEventListener('click',()=>{resultsHistory.length=0;renderHistory();byId('result-panel').hidden=true;status('Resultados de esta página eliminados.');toggleButtons();});
byId('download-results').addEventListener('click',()=>{
 const report={version:'0.3.0',exportadoEn:new Date().toISOString(),nota:'Experimentos locales con datos independientes del inventario. Las esperas son simuladas; los tiempos corresponden a este equipo.',resultados:resultsHistory};
 const url=URL.createObjectURL(new Blob([JSON.stringify(report,null,2)],{type:'application/json'}));const link=node('a');link.href=url;link.download='rutabus-laboratorio-'+new Date().toISOString().replace(/[:.]/g,'-')+'.json';document.body.append(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),0);
});
async function refresh(){
 if(refreshing)return;refreshing=true;
 try{
  const [mr,er]=await Promise.all([fetch('/api/metricas',{cache:'no-store'}),fetch('/api/actividad',{cache:'no-store'})]);
  if(!mr.ok||!er.ok)throw new Error();const m=await mr.json(),events=await er.json();
  for(const [id,key] of [['attempts','solicitudesRetencion'],['created','retencionesCreadas'],['conflicts','conflictos']])byId(id).textContent=m[key];
  byId('payments').textContent=m.pagosActivos+' / '+m.limitePagos;byId('lab-status').textContent='Actualizado: '+new Date().toLocaleTimeString('es-PE');
  const list=byId('events');list.replaceChildren();for(const e of events.slice(0,20)){const li=node('li',e.estado+' · '+e.metodo+' '+e.ruta+' · ');li.append(node('code',e.hilo+' · '+e.ms+' ms'));list.append(li);}
 }catch{byId('lab-status').textContent='No se pudo contactar con el servidor.';}finally{refreshing=false;}
}
refresh();setInterval(refresh,2000);
