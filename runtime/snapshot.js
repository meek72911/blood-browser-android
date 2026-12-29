// Restricted synthetic DOM facade. The script only sees the two reviewed fixture nodes.
function(snapshot, href) {
  'use strict';
  const byID=new Map(), listeners=new Map(), updates=[];
  for(const [id,initial,initialClass] of snapshot) {
    let text=initial, token='';
    const node=Object.freeze({
      get textContent(){return text;},
      set textContent(value){
        if(typeof value!=='string'||value.length>512||updates.length>=8)throw Error("text bound");
        text=value;
        updates.push([id,token,text]);
      },
      classList:Object.freeze({add(value){
        if(token || !/^[A-Za-z0-9_-]{1,64}$/.test(value))throw Error("class bound");
        if(value!==initialClass)token=value;
      }}),
      addEventListener(type,callback){
        if(type!=='click'||typeof callback!=='function'||listeners.has(id))throw Error("unexpected event");
        listeners.set(id,callback);
      }
    });
    byID.set(id,node);
  }
  const document=Object.freeze({querySelector(selector){
    if(!/^#[A-Za-z0-9_-]{1,64}$/.test(selector))throw Error("unsupported selector");
    return byID.get(selector.slice(1))||null;
  }});
  const location=Object.freeze({href});
  class URL {
    constructor(value){
      if(value!==href)throw Error("unexpected URL");
      const query=value.split('?')[1];
      this.searchParams=Object.freeze({get(k){
        if(!query)return null;
        if(k!=='q'||!query.startsWith('q=')||query.includes('&'))throw Error("query subset");
        return decodeURIComponent(query.slice(2).replace(/\+/g,' '));
      }});
    }
  }
  const read=()=>Promise.resolve().then(()=>JSON.stringify(updates));
  return Object.freeze({document,location,URL,read,click(id){
    const handler=listeners.get(id);
    if(!handler)throw Error("unknown target");
    handler.call(byID.get(id));
    return read();
  }});
}
