<script setup lang="ts">
import { computed, nextTick, ref, shallowRef, useId, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { confirm } from '../utils'
import { guardEdit } from './workspace'

defineOptions({ inheritAttrs:false })
const props = defineProps<{modelValue:boolean; scope:string; title:string; saving?:boolean}>()
const emit = defineEmits<{close:[]}>()
const dialog=ref<InstanceType<typeof ElDialog>>()
const changed=ref(false)
let pending=false
type Control=HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement
type Problem={node:Control;text:string;id:string;description:string|null}
const problems=shallowRef<Problem[]>([])
const summary=ref<HTMLElement>()
const uid=useId()
let sequence=0
let focusQueued=false
const dirty=computed(()=>changed.value && props.modelValue)
guardEdit({scope:props.scope,label:()=>props.title,dirty:()=>dirty.value})
function release(issue:Problem) {
  issue.node.removeAttribute('aria-invalid')
  if(issue.description===null)issue.node.removeAttribute('aria-describedby')
  else issue.node.setAttribute('aria-describedby',issue.description)
}
function reset(){
  changed.value=false
  problems.value.forEach(release)
  problems.value=[]
}
watch(()=>props.modelValue,reset)
function problemText(node:Control) {
  const field=node.getAttribute('aria-label') || node.labels?.item(0)?.firstChild?.textContent?.trim() || node.getAttribute('placeholder') || '此项'
  const v=node.validity
  if(v.badInput) return field+'需要填写有效的数值'
  if(v.valueMissing) return (node instanceof HTMLSelectElement?'请选择':'请填写')+field
  if(node instanceof HTMLInputElement) {
    if(v.rangeUnderflow)return field+'不能小于 '+node.min
    if(v.rangeOverflow)return field+'不能大于 '+node.max
    if(v.stepMismatch)return field+'的数值间隔应为 '+(node.step||'1')
    if(v.tooShort)return field+'至少填写 '+node.minLength+' 个字符'
  }
  return field+'格式有误，请检查后再保存'
}
function invalid(event:Event){
  const node=event.target as Control
  event.preventDefault()
  if(!problems.value.some(i=>i.node===node)){
    const id=uid+'-issue-'+ ++sequence
    const description=node.getAttribute('aria-describedby')
    node.setAttribute('aria-invalid','true')
    node.setAttribute('aria-describedby',[description,id].filter(Boolean).join(' '))
    problems.value=[...problems.value,{node,id,description,text:problemText(node)}]
  }
  if(!focusQueued) {
    focusQueued=true
    void nextTick(()=>{focusQueued=false;summary.value?.focus()})
  }
}
// Only update validation after v-model sees the input. A capture handler can
// redraw the form with the previous value before Vue receives the event.
function edited(event?:Event){
  if(event instanceof InputEvent && event.isComposing) return
  changed.value=true
  if(!problems.value.length)return
  void nextTick(()=>{
    problems.value=problems.value.filter(issue=>{
      if(!issue.node.isConnected||!issue.node.willValidate||issue.node.validity.valid){release(issue);return false}
      issue.text=problemText(issue.node)
      return true
    })
  })
}
async function beforeClose(done:()=>void){
  if(pending || props.saving)return
  pending=true
  try{
    if(!dirty.value || await confirm('“'+props.title+'”有尚未保存的更改。离开后将丢失这些输入。','放弃更改？','放弃更改')){
      if (props.modelValue && !props.saving)done()
    }
  }finally{pending=false}
}
function requestClose(){dialog.value?.handleClose()}
</script>
<template>
  <ElDialog ref="dialog" v-bind="$attrs" :title="title" :model-value="modelValue"
    class="side-editor" :before-close="beforeClose" :close-on-click-modal="false" append-to-body
    destroy-on-close @close="emit('close')">
    <div class="editor-inputs" @invalid.capture="invalid" @input="edited" @change="edited">
      <div v-if="problems.length" ref="summary" class="editor-issues" role="alert" tabindex="-1">
        <strong><I name="ShieldAlert" :size="16" />请核对 {{ problems.length }} 项内容</strong>
        <button v-for="item in problems" :id="item.id" :key="item.id" type="button" @click="item.node.focus()">{{item.text}}</button>
      </div>
      <slot :close="requestClose" :edited="edited" />
    </div>
  </ElDialog>
</template>
<style>
.el-dialog.side-editor {margin:0 0 0 auto!important;width:min(100%,var(--el-dialog-width,510px))!important;max-width:100%!important;height:100vh;height:100dvh;max-height:100dvh!important;padding:0;display:flex;flex-direction:column;border-radius:0;box-shadow:-4px 0 18px #17203314}
.side-editor .el-dialog__header {margin:0;padding:16px 54px 16px 20px;border-bottom:1px solid var(--line);flex-shrink:0}
.side-editor .el-dialog__title {font-size:17px;font-weight:600}
.side-editor .el-dialog__headerbtn {top:7px;right:10px;width:40px;height:40px}
.side-editor .el-dialog__body{padding:20px 20px calc(24px + env(safe-area-inset-bottom));overflow-y:auto;overscroll-behavior:contain;min-height:0}
.side-editor form {min-width:0}
.side-editor input,.side-editor select,.side-editor textarea {max-width:100%;min-width:0;scroll-margin:20px}
.side-editor [aria-invalid="true"]{outline:2px solid var(--danger);outline-offset:1px}
.editor-issues{background:var(--alert-bg);color:var(--night-copy-red,#991b1b);border-left:4px solid var(--danger);padding:12px;margin-bottom:20px}
.editor-issues strong{display:flex;gap:6px;align-items:center}
.editor-issues button{display:block;text-align:left;color:inherit;border:0;background:none;padding:6px 0;min-height:32px;white-space:normal;text-decoration:underline}
@media (max-width:600px){
 .side-editor .el-dialog__body{padding:16px 12px calc(16px + env(safe-area-inset-bottom))}
 .side-editor .split{grid-template-columns:1fr}
 .side-editor form button,.side-editor .el-dialog__headerbtn {min-height:44px;min-width:44px}
}
</style>

