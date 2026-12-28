/**
 * A4 模拟单据，在浏览器内生成。仅将页面明确选取的字段传给此模块。
 * 仅嵌入本次用到的字形。Type 3 字符蒙版来自系统字体，ToUnicode 保留复制与搜索。
 * 所有 PDF 对象都用 ASCII 写入，字节偏移等于字符串长度。
 */
export type PaperRow = [label: string, value: string]
export type Paper = { title: string; subtitle: string; rows: PaperRow[] }
const ink='0.06 0.16 0.23', muted='0.26 0.36 0.42', teal='0.00 0.43 0.40'
const hex=(n:number,pad=2)=>n.toString(16).padStart(pad,'0').toUpperCase()
const raw=(s:string)=>'<< /Length '+s.length+' >>\nstream\n'+s+'\nendstream'
const ref=(i:number)=>i+' 0 R'

type Letter = {page: number; code:number; width:number; value:string}

function lettering() {
  const canvas=document.createElement('canvas')
  canvas.width=128;canvas.height=136
  const ctx=canvas.getContext('2d',{willReadFrequently:true})
  if (!ctx) throw new Error('当前浏览器无法生成文档')
  ctx.font='100px "PingFang SC","Microsoft YaHei","Noto Sans CJK SC",Arial,sans-serif'
  ctx.textBaseline='alphabetic'
  ctx.direction='ltr'
  const letters=new Map<string,Letter>()
  const sets:Letter[][]=[]
  function letter(value:string) {
    const previous=letters.get(value)
    if (previous) return previous
    const page=Math.floor(letters.size / 200)
    const set=(sets[page]??=[])
    const item={value,page,code:set.length+1,width:Math.min(109, Math.max(12, Math.ceil(ctx!.measureText(value).width)))}
    letters.set(value,item)
    set.push(item)
    return item
  }
  function mask(g:Letter){
    const width=g.width+' 0 -12 -28 116 108 d1\n'
    if(!g.value.trim())return width
    ctx!.clearRect(0,0,128,136)
    ctx!.fillText(g.value,12,108,109)
    const data=ctx!.getImageData(0,0,128,136).data
    let encoded='',bits=0
    for(let i=3;i<data.length;i+=4) {
      bits=(bits<<1)|(data[i]!>=100?1:0)
      if (i%32===31) {encoded+=hex(bits);bits=0}
    }
    return width+'q 128 0 0 136 -12 -28 cm\nBI /W 128 /H 136 /IM true /BPC 1 /D [1 0] /F /AHx ID\n'+encoded+'>\nEI\nQ'
  }
  function fonts(add:(data:string)=>number) {
    return sets.map((set,index)=>{
      const map=['/CIDInit /ProcSet findresource begin','12 dict begin','begincmap',
        '/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def',
        '/CMapName /DrUnicode'+index+' def','/CMapType 2 def','1 begincodespacerange','<00> <FF>','endcodespacerange']
      for(let start=0;start<set.length;start+=100){
        const block=set.slice(start,start+100)
        map.push(block.length+' beginbfchar',...block.map(g=>'<'+hex(g.code)+'> <'+g.value.split('').map(u=>hex(u.charCodeAt(0),4)).join('')+'>'),'endbfchar')
      }
      map.push('endcmap','CMapName currentdict /CMap defineresource pop','end','end')
      const unicode=add(raw(map.join('\n')))
      const names=set.map(g=>'/g'+g.code)
      const chars=set.map((g,i)=>names[i]+' '+ref(add(raw(mask(g))))).join(' ')
      const font=add('<< /Type /Font /Subtype /Type3 /FontBBox [-12 -28 116 108] /FontMatrix [0.01 0 0 0.01 0 0] '+
        '/CharProcs << '+chars+' >> /Encoding << /Type /Encoding /Differences [1 '+names.join(' ')+'] >> '+
        '/FirstChar 1 /LastChar '+set.length+' /Widths ['+set.map(g=>g.width).join(' ')+'] '+
        '/Resources << /ProcSet [/PDF /ImageB] >> /ToUnicode '+ref(unicode)+' >>')
      return '/F'+index+' '+ref(font)
    }).join(' ')
  }
  return {letter,fonts}
}

export function makePaper(doc:Paper): Blob {
  const {letter,fonts}=lettering()
  const pages:string[][]=[]
  let lines:string[]=[], cursor=0
  function text(s:string,x:number,y:number,pt:number,color=ink){
    if(!s)return
    let run='',font=-1
    for (const value of s) {
      const g=letter(value)
      if(font!==g.page){
        if(font>=0) run+='> Tj '
        run+='/F'+g.page+' '+pt+' Tf <'
        font=g.page
      }
      run+=hex(g.code)
    }
    lines.push('BT '+color+' rg '+x+' '+(842-y)+' Td '+run+'> Tj ET')
  }
  function wrap(s:string,width:number,pt:number){
    const result:string[]=[]
    for(const paragraph of s.replaceAll('\r','').replace(/[\u0000-\u0009\u000b-\u001f\u007f]/g,' ').split('\n')){
      let line='',w=0
      for (const char of paragraph) {
        const advance=letter(char).width*pt/100
        if (line && w+advance>width){result.push(line);line='';w=0}
        w+=advance;line+=char
      }
      result.push(line)
    }
    return result
  }
  function rule(y:number) {lines.push('0.83 0.88 0.90 rg 46 '+(842-y)+' 503 0.65 re f')}
  function page(){
    lines=[];pages.push(lines)
    lines.push(teal+' rg 46 780 19 7 re f 52 774 7 19 re f')
    text('东软云医疗',75,63,13,teal)
    text('门诊服务    /    教学模拟',409,62,11,muted)
    text(doc.title,46,109,23)
    cursor=135
    for(const str of wrap(doc.subtitle,488,11)){text(str,47,cursor,11,muted);cursor+=18}
    lines.push('0.91 0.97 0.96 rg 46 '+(842-cursor-31)+' 503 31 re f')
    text('项目',56,cursor+21,11,teal)
    text('明细',191,cursor+21,11,teal)
    cursor+=31
  }
  page()
  for(const [name,value] of doc.rows){
    const left=wrap(name,122,11),right=wrap(value||'—',347,12)
    const n=Math.max(left.length,right.length)
    if(cursor+Math.min(n,3)*19+16>751)page()
    for(let i=0;i<n;i++){
      if(cursor+35>751) {page(); if(i>=left.length)text('（续）',56,cursor+23,11,muted)}
      text(left[i]||'',56,cursor+23,11,muted)
      text(right[i]||'',191,cursor+23,12)
      cursor+=19
    }
    cursor+=16;rule(cursor)
  }
  pages.forEach((parts,i)=>{
    lines=parts
    rule(771)
    text('教学模拟文件，不能用于诊疗、取药或报销。请妥善保管。',46,795,10,muted)
    text(String(i+1)+' / '+pages.length,490,795,10,teal)
  })
  const objects=['<< /Type /Catalog /Pages 2 0 R >>','']
  const add=(data:string)=>objects.push(data)
  const resources=add('<< /Font << '+fonts(add)+' >> >>')
  const ids=pages.map(parts=>add('<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources '+ref(resources)+' /Contents '+ref(add(raw(parts.join('\n'))))+' >>'))
  objects[1]='<< /Type /Pages /Kids ['+ids.map(ref).join(' ')+'] /Count '+ids.length+' >>'
  const file=['%PDF-1.4\n']
  let offset=file[0]!.length
  const table=['xref','0 '+(objects.length+1),'0000000000 65535 f ']
  objects.forEach((data,i)=>{
    const part=(i+1)+' 0 obj\n'+data+'\nendobj\n'
    file.push(part)
    table.push(String(offset).padStart(10,'0')+' 00000 n ')
    offset+=part.length
  })
  file.push(table.join('\n')+'\ntrailer\n<< /Size '+(objects.length+1)+' /Root 1 0 R >>\nstartxref\n'+offset+'\n%%EOF\n')
  return new Blob(file,{type:'application/pdf'})
}
