<template>
  <section class="evidence-comparison" :class="{ 'compact-comparison': compactCompare }" :aria-labelledby="headingId">
    <header>
      <div>
        <h3 :id="headingId"><AppIcon name="Picture" :size="18" />{{ originalsOnly ? '原图浏览' : '图片对照' }}</h3>
        <p v-if="pairs.length">支持按文件名检索，或在翻页区使用左右方向键逐张浏览。</p>
      </div>
      <el-select-v2 v-if="pairs.length" :model-value="current?.key" :options="options" filterable
                    popper-class="evidence-file-select-popper" :title="current?.label"
                    aria-label="选择对照图片" placeholder="查找图片文件名" @change="selection = $event">
        <template #default="{ item }">
          <span class="evidence-option-label" :title="item.label">{{ item.label }}</span>
        </template>
      </el-select-v2>
    </header>
    <div v-if="current" class="comparison-toolbar">
      <p class="comparison-selection" :title="current.label">
        <strong>{{ current.label }}</strong>
        <span v-if="!originalsOnly && unpairedCount">{{ unpairedCount }} 张仅有原图或标注图</span>
      </p>
      <ImageListNavigation ref="pager" :index="currentIndex" :total="pairs.length" @select="selectIndex" />
    </div>
    <ImageAnnotationReview v-if="annotationKey" ref="annotationReviewRef" :key="taskId+'|'+annotationKey" :task-id="taskId" :source-key="annotationKey"
      :file-name="current.name" :original-url="evidencePreviewUrl(current.original)" :allow-edit="editAnnotations"
      @rendition="onRendition" @editable="annotationEditable = $event" @corrections-updated="emit('corrections-updated', $event)"/>
    <div v-if="reviewed" class="annotation-controls"><button type="button" @click="showModel=!showModel">{{showModel?'查看人工标注':'对照模型标注'}}</button></div>
    <ReviewModelTrialBar
      v-if="trialSourceKey"
      :task-id="taskId"
      :source-key="trialSourceKey"
      :can-import="!!(annotationKey && annotationEditable)"
      :trial="currentTrial"
      @result="onTrialResult"
      @clear="clearCurrentTrial"
      @import="importTrialToAnnotation"
    />
    <div v-if="currentHasNoAnnotations" class="no-annotation-alert" role="alert">
      <AppIcon name="Warning" :size="18" class="no-annotation-alert-icon" />
      <div class="no-annotation-alert-body">
        <strong>重点核对：当前图片暂无检测标注（可能存在漏检）</strong>
        <span>请仔细核对原图，若存在漏检目标可点击「立即补标」新增标注框，或使用上方模型试跑辅助核对。</span>
      </div>
      <el-button v-if="annotationEditable" type="warning" size="small" @click="annotationReviewRef?.openEditor()">立即补标</el-button>
    </div>
    <ul v-if="maintenanceRows.length" class="image-maintenance" aria-label="本图缺陷维修建议">
      <li v-for="row in maintenanceRows" :key="row.label">{{ row.label }} × {{ row.count }} · <strong>{{ row.action }}</strong></li>
    </ul>
    <p v-if="current?.ambiguous" class="comparison-note"><AppIcon name="Warning" :size="15" />同名文件不唯一，当前仅显示单份资料，请结合任务中的存储记录核对。</p>
    <div v-if="!pairs.length" class="comparison-note comparison-empty">
      <AppIcon name="Files" :size="16" /><span>本次读取未返回可预览的原图或标注图。</span><slot name="empty-action" />
    </div>
    <div v-else class="comparison-images" :class="{ 'has-trial': !!currentTrial, 'single-side': activeSides.length === 1 }">
      <figure v-for="side in sideViews" :key="side.key" :class="{ 'trial-figure': side.key === 'trial' }">
        <figcaption>
          <strong>{{ side.label }}</strong>
          <a v-if="side.url && side.key !== 'trial'" :href="side.url" :aria-label="'在新标签页打开'+side.label+'：'+(current.name || '名称未记录')" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer"><span class="external-label">新标签页打开</span><AppIcon name="TopRight" :size="13" /></a>
          <a v-else-if="side.url && side.key === 'trial'" :href="side.url" :download="(current?.name || 'image') + '-模型试跑.jpg'"><span class="external-label">下载试跑图</span><AppIcon name="Download" :size="13" /></a>
        </figcaption>
        <button v-if="side.url && !side.failed" type="button" class="comparison-image-button" :aria-label="'放大'+side.label+'：'+(current.name || '名称未记录')" @click="openZoom(side)"><img :key="side.url" :src="side.url" :alt="side.label+' '+(current.name || '名称未记录')" loading="lazy" decoding="async" @load="markLoaded(side.key,$event.currentTarget.getAttribute('src'))" @error="markFailed(side.key, $event.currentTarget.getAttribute('src'))"/><span :role="side.loaded ? undefined : 'status'"><AppIcon :name="side.loaded ? 'Search' : 'Connection'" :size="14" />{{ side.loaded ? '放大核对' : '正在读取图片' }}</span></button>
        <div v-else class="comparison-image-empty" :data-state="side.file ? 'unavailable' : 'missing'"><AppIcon :name="side.file ? 'Warning' : 'Picture'" :size="25" /><strong><OssPreviewFailure v-if="side.failed" :src="side.url" :fallback="side.emptyTitle" /><template v-else>{{ side.emptyTitle }}</template></strong><p v-if="!side.failed || !side.url">{{ side.emptyDescription }}</p><el-button v-if="side.url" size="small" :aria-label="'重新读取'+side.label" @click="retryImage(side)"><AppIcon name="Refresh" :size="14" />重新读取图片</el-button></div>
        <p class="comparison-filename" :title="side.file?.imageName || undefined">{{ side.file?.imageName || '名称未记录' }}</p>
      </figure>
    </div>
    <el-dialog v-model="zoomOpen" :title="zoomTitle" width="min(1100px, 96vw)" append-to-body class="evidence-zoom-dialog" @opened="zoomPager?.focus()">
      <div v-if="!zoomUrl" class="comparison-image-empty"><strong>当前图片没有可打开的{{ zoomSideLabel }}</strong></div><div v-else-if="zoomError" class="comparison-image-empty" data-state="unavailable" role="alert"><AppIcon name="Warning" :size="26" /><strong><OssPreviewFailure :src="zoomUrl" /></strong></div><img v-else :key="zoomUrl" :src="zoomUrl" :alt="zoomTitle" class="comparison-zoom-image" @error="zoomError = $event.currentTarget.getAttribute('src') === zoomUrl"/>
      <template #footer><div class="comparison-zoom-actions"><ImageListNavigation v-if="current" ref="zoomPager" :index="currentIndex" :total="pairs.length" @select="selectIndex" /><a v-if="zoomUrl && zoomSide !== 'trial'" :href="zoomUrl" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">在新标签页打开原预览<AppIcon name="TopRight" :size="14" /></a><el-button @click="zoomOpen = false">关闭图片</el-button></div></template>
    </el-dialog>
  </section>
</template>

<script setup>
import ImageAnnotationReview from './ImageAnnotationReview.vue'
import ReviewModelTrialBar from './ReviewModelTrialBar.vue'
import {annotationClasses} from '../utils/annotationGeometry'
import { formatTrialCaption, formatTrialThreshold } from '../utils/reviewModelPreview'
import OssPreviewFailure from '@/components/OssPreviewFailure.vue'
import { computed, getCurrentInstance, ref, watch } from 'vue'
import AppIcon from './AppIcon.vue'
import {imageMaintenance} from '../utils/modelMaintenance'
import ImageListNavigation from './ImageListNavigation.vue'
import { evidenceComparisonPairs, evidencePreviewUrl } from '../utils/evidencePresentation'
const props = defineProps({ compactCompare: Boolean, originalsOnly: Boolean, editAnnotations: Boolean, maintenance: Object, defects: Array, taskId: String, initialAnnotationUrl: { type: String, default: '' }, originals: { type: Array, default: () => [] }, annotations: { type: Array, default: () => [] } })
const emit = defineEmits(['corrections-updated'])
const headingId = 'evidence-comparison-' + getCurrentInstance().uid
const selection = ref(''), failed = ref(new Set()), loaded = ref(new Set()), zoomOpen = ref(false), zoomError = ref(false)
const pager = ref(null), zoomPager = ref(null), zoomSide = ref('original')
const annotationReviewRef = ref(null), annotationEditable = ref(false)
const trialResults = ref({})
const sides = [{ key: 'original', label: '原图' }, { key: 'annotation', label: '标注图' }]
const pairs = computed(() => evidenceComparisonPairs(props.originals, props.annotations))
const unpairedCount = computed(() => pairs.value.filter(pair => !pair.original || !pair.annotation).length)
const options = computed(() => pairs.value.map(pair => ({ value: pair.key, label: pair.label })))
const currentIndex = computed(() => Math.max(0, pairs.value.findIndex(pair => pair.key === selection.value)))
const current = computed(() => pairs.value[currentIndex.value])
const annotationKey=computed(()=>props.taskId && !current.value?.ambiguous && current.value?.annotation && evidencePreviewUrl(current.value.original) && current.value.original?.objectKey)
const trialSourceKey = computed(() => (props.editAnnotations && props.taskId && !current.value?.ambiguous && current.value?.original?.objectKey) || '')
const currentTrial = computed(() => (trialSourceKey.value ? trialResults.value[trialSourceKey.value] || null : null))
const activeSides = computed(() => {
  const base = props.originalsOnly ? [sides[0]] : sides
  return currentTrial.value ? [...base, { key: 'trial', label: formatTrialCaption(currentTrial.value) }] : base
})
const reviewed=ref(null), showModel=ref(false)
watch([annotationKey,()=>props.taskId],()=>{reviewed.value=null;showModel.value=false;annotationEditable.value=false},{flush:'sync'})
watch(()=>props.taskId,()=>{trialResults.value={}},{flush:'sync'})
function onRendition(data){reviewed.value=data;showModel.value=false}
function onTrialResult({ sourceKey, preview }) {
  if (!sourceKey || !preview) return
  trialResults.value = { ...trialResults.value, [sourceKey]: preview }
}
function clearCurrentTrial() {
  if (!trialSourceKey.value || !trialResults.value[trialSourceKey.value]) return
  const next = { ...trialResults.value }
  delete next[trialSourceKey.value]
  trialResults.value = next
  if (zoomSide.value === 'trial') zoomOpen.value = false
}
function importTrialToAnnotation(trial) {
  if (!trial || !annotationReviewRef.value) return
  const modelName = trial.modelName || (trial.modelId ? `模型 #${trial.modelId}` : '试跑模型')
  annotationReviewRef.value.openWithTargets(Array.isArray(trial.detections) ? trial.detections : [], {
    label: `${modelName}（阈值 ${formatTrialThreshold(trial.threshold)}）`
  })
}
const maintenanceRows=computed(()=>{
  if(!reviewed.value || showModel.value)return imageMaintenance(props.maintenance,props.defects,current.value)
  const counts=new Map()
  for(const t of reviewed.value.edition.targets)counts.set(t.label,(counts.get(t.label)||0)+1)
  return [...counts].map(([code,count])=>({label:annotationClasses[code][0],count,
    action:props.maintenance?.groups?.find(g=>g.categories.some(c=>c.code===code))?.label || '待核对'}))
})
const currentHasNoAnnotations = computed(() => Boolean(
  props.editAnnotations && current.value && !props.originalsOnly && !current.value.ambiguous && maintenanceRows.value.length === 0
))
const selectIndex = index => { if (pairs.value[index]) selection.value = pairs.value[index].key }
const imageUrl = side => {
  if (side === 'trial') return currentTrial.value?.annotationUrl || ''
  return side==='annotation' && reviewed.value && !showModel.value ? reviewed.value.url : evidencePreviewUrl(current.value?.[side])
}
const sideLabel = side => {
  if (!side) return ''
  if (side.key === 'trial') return formatTrialCaption(currentTrial.value)
  return side.key==='annotation' && reviewed.value ? (showModel.value?'模型标注图':'人工标注图') : side.label
}
const sideViews = computed(() => activeSides.value.map(side => {
  if (side.key === 'trial') {
    const trial = currentTrial.value
    const url = trial?.annotationUrl || ''
    return {
      ...side,
      label: sideLabel(side),
      file: trial ? { imageName: `${trial.modelName || ('模型 #' + trial.modelId)} · 检出 ${trial.targetCount ?? 0} 个目标` } : null,
      url,
      loaded: loaded.value.has('trial:' + url),
      failed: !!url && failed.value.has('trial:' + url),
      emptyTitle: '暂无试跑标注图',
      emptyDescription: '请选择模型点击试跑当前图。'
    }
  }
  const file=current.value?.[side.key],url=imageUrl(side.key)
  const unavailable=!!file && (!url || failed.value.has(side.key+':'+url))
  return {...side,label:sideLabel(side),file,url,loaded:loaded.value.has(side.key+':'+url),failed:unavailable,emptyTitle:unavailable?'图片暂不可读取':current.value?.ambiguous?'未自动匹配':'暂无'+side.label,emptyDescription:unavailable?url?'可重新读取图片、在新标签页打开，或重新读取任务详情。':'已返回图片资料，但没有可使用的预览地址，请重新读取任务详情。':current.value?.ambiguous?'同名资料存在多份，请分别核对。':'当前任务没有返回对应图片资料。'}
}))
const markFailed = (side, source) => { failed.value = new Set([...failed.value, side + ':' + source]) }
const markLoaded = (side, source) => { loaded.value = new Set([...loaded.value, side + ':' + source]) }
function retryImage(side) {
  if(!side.url || imageUrl(side.key)!==side.url)return
  const key=side.key+':'+side.url,nextFailed=new Set(failed.value),nextLoaded=new Set(loaded.value)
  nextFailed.delete(key);nextLoaded.delete(key);loaded.value=nextLoaded;failed.value=nextFailed
}
const zoomSideLabel = computed(() => sideLabel(activeSides.value.find(side => side.key === zoomSide.value) || activeSides.value[0]))
const zoomUrl = computed(() => imageUrl(zoomSide.value))
const zoomTitle = computed(() => zoomSideLabel.value + ' · ' + (current.value?.label || '名称未记录'))
function openZoom(side) {
  if (!side.url || side.failed) return
  zoomSide.value = side.key
  zoomError.value = false
  zoomOpen.value = true
}
watch(() => [props.taskId, props.initialAnnotationUrl], () => {
  const start = props.initialAnnotationUrl && pairs.value.find(pair => evidencePreviewUrl(pair.annotation) === props.initialAnnotationUrl)
  selection.value = start?.key || ''
  failed.value = new Set()
  loaded.value = new Set()
  zoomOpen.value = false
}, { immediate: true })
watch(zoomUrl, () => { zoomError.value = false })
defineExpose({ focusNavigation: () => pager.value?.focus() })
</script>

<style scoped>
.image-maintenance{display:flex;flex-wrap:wrap;gap:6px 14px;list-style:none;margin:8px 0 12px;padding:0;color:var(--app-text-secondary);font-size:13px}.image-maintenance strong{color:var(--app-text)}
.evidence-comparison { min-width: 0; padding: 18px 20px; margin-bottom: 18px; border: 1px solid var(--surface-line, #e4e9f0); border-radius: 12px; background: #ffffff; }
.evidence-comparison > header { display: flex; flex-wrap: wrap; align-items: flex-start; justify-content: space-between; gap: 12px 16px; margin-bottom: 14px; }
.evidence-comparison h3 { display: flex; align-items: center; gap: 8px; font-size: 15px; font-weight: 650; color: var(--app-text, #0f172a); margin: 0; }
.evidence-comparison h3 .el-icon { color: var(--app-primary, #2563eb); }
.evidence-comparison header p { margin: 4px 0 0; color: var(--app-text-secondary, #475569); font-size: 12px; line-height: 1.65; }
.evidence-comparison header :is(.el-select,.el-select-v2) { width: min(480px, 100%); }
.comparison-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 8px 16px; flex-wrap: wrap; margin-bottom: 14px; padding: 10px 14px; border-radius: 10px; background: #f8fafd; border: 1px solid var(--surface-line, #e4e9f0); }
.comparison-selection { flex: 1 1 260px; min-width: 0; display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 10px; margin: 0; color: var(--app-text, #0f172a); font-size: 13px; line-height: 1.5; overflow-wrap: anywhere; word-break: break-all; }
.comparison-selection > strong { font-weight: 600; }
.comparison-selection > span { color: var(--app-text-secondary, #64748b); font-size: 12px; }
.comparison-images { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; }
.comparison-images.single-side { grid-template-columns: minmax(0, 1fr); }
.comparison-images.has-trial { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.comparison-images figure { min-width: 0; margin: 0; overflow: hidden; border: 1px solid var(--surface-line, #e4e9f0); border-radius: 11px; background: #ffffff; transition: border-color 150ms ease, box-shadow 150ms ease; }
.comparison-images figure:hover { border-color: #cbd5e1; box-shadow: 0 4px 14px -8px rgba(15, 23, 42, 0.14); }
.comparison-images figure.trial-figure { border-color: #bfd4f6; }
.comparison-images figure.trial-figure figcaption { background: #eff5ff; border-bottom-color: #d6e4fb; color: var(--app-primary-deep, #143967); }
.comparison-images figcaption { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; padding: 10px 14px; background: #f8fafd; border-bottom: 1px solid var(--surface-line, #e4e9f0); font-size: 12.5px; color: var(--app-text, #0f172a); }
.comparison-images figcaption a { display: inline-flex; align-items: center; gap: 4px; color: var(--app-primary, #2563eb); font-size: 12px; font-weight: 500; text-decoration: none; text-underline-offset: 3px; }
.comparison-images figcaption a:hover { text-decoration: underline; }
.comparison-image-button { display: block; position: relative; width: 100%; height: 290px; padding: 0; border: 0; background: #f1f5f9; cursor: zoom-in; overflow: hidden; }
.comparison-images.single-side .comparison-image-button { height: 360px; }
.comparison-image-button img { display: block; width: 100%; height: 100%; object-fit: contain; }
.comparison-image-button > span { position: absolute; display: inline-flex; align-items: center; gap: 5px; bottom: 10px; right: 10px; padding: 5px 10px; border: 1px solid rgba(203, 213, 225, 0.9); border-radius: 999px; background: rgba(255, 255, 255, 0.94); color: var(--app-text-secondary, #334155); font-size: 11.5px; font-weight: 550; box-shadow: 0 2px 6px rgba(15, 23, 42, 0.08); }
.comparison-image-button:hover > span { color: var(--app-primary, #2563eb); border-color: #93c5fd; background: #ffffff; }
.comparison-image-empty { display: flex; min-height: 290px; flex-direction: column; align-items: center; justify-content: center; gap: 9px; padding: 20px; background: #f8fafc; color: var(--app-text-muted, #64748b); font-size: 12px; text-align: center; }
.comparison-image-empty p { max-width: 32ch; margin: 0; line-height: 1.75; }
.comparison-image-empty > .el-icon { color: var(--app-primary, #2563eb); }
.comparison-image-empty[data-state=unavailable] > .el-icon { color: var(--app-warning); }
.comparison-filename { margin: 0; padding: 9px 14px; border-top: 1px solid var(--surface-line, #e4e9f0); background: #ffffff; color: var(--app-text-secondary, #475569); font-size: 12px; line-height: 1.6; overflow-wrap: anywhere; word-break: break-all; }
.comparison-note { display: flex; align-items: flex-start; gap: 7px; padding: 10px 12px; color: var(--app-warning); background: var(--app-warning-soft); border-radius: 8px; line-height: 1.8; font-size: 12px; }
.comparison-empty { align-items:center; flex-wrap:wrap; }
.comparison-empty :deep(a) { color:var(--app-primary-active); text-decoration:underline; }
.comparison-note .el-icon { flex-shrink: 0; margin-top: 3px; }
.comparison-zoom-note { display:flex; align-items:flex-start; gap:8px; margin:0 0 16px; font-size:12px; line-height:1.85; color:var(--app-text-secondary); }
.comparison-zoom-note > .el-icon { flex-shrink:0; margin-top:3px; color:var(--app-primary); }
.comparison-zoom-image { display:block; width:100%; max-height:60vh; max-height:60dvh; object-fit:contain; background:var(--app-bg); border-radius:8px; }
.comparison-zoom-actions { display:flex; align-items:center; justify-content:flex-end; flex-wrap:wrap; gap:10px 18px; }
.comparison-zoom-actions a { display:inline-flex; align-items:center; gap:6px; color:var(--app-primary); font-size:12px; line-height:1.8; text-underline-offset:3px; }
.evidence-comparison :is(button,a):focus-visible,.comparison-zoom-actions :is(button,a):focus-visible { outline:2px solid var(--app-primary); outline-offset:3px; }
.comparison-image-button > span { transition:background-color 180ms ease,color 180ms ease; }
@media(max-width:920px) { .comparison-images.has-trial { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media(max-width:640px) { .evidence-comparison { padding-bottom:18px; }.comparison-images, .comparison-images.has-trial { grid-template-columns:minmax(0,1fr); }.comparison-image-button { height:230px; }.comparison-image-empty { min-height:230px; } }
@media(max-width:640px) {
  .compact-comparison > header { gap:8px; margin-bottom:8px; }
  .compact-comparison header p { display:none; }
  .compact-comparison .comparison-toolbar { margin-bottom:8px; }
  .compact-comparison .comparison-images { grid-template-columns:repeat(2,minmax(0,1fr)); gap:8px; }
  .compact-comparison figcaption { padding:0 7px; gap:0 4px; }
  .compact-comparison figcaption a { justify-content:center; width:36px; min-height:36px; }
  .compact-comparison .external-label { display:none; }
  .compact-comparison .comparison-image-button { height:clamp(104px, 34vw, 158px); }
  .compact-comparison .comparison-image-button > span { right:4px; bottom:4px; gap:3px; padding:3px 4px; }
  .compact-comparison .comparison-image-empty { min-height:132px; padding:8px; }
  .compact-comparison .comparison-filename { padding:5px 7px; font-size:11px; }
}
.no-annotation-alert {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 10px 0 12px;
  padding: 12px 16px;
  border: 1px solid #f59e0b;
  border-left: 4px solid #d97706;
  border-radius: 10px;
  background: #fffbeb;
  color: #92400e;
}
.no-annotation-alert-icon {
  flex: 0 0 auto;
  color: #d97706;
}
.no-annotation-alert-body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 1.5;
}
.no-annotation-alert-body strong {
  font-size: 14px;
  color: #78350f;
}
@media(prefers-reduced-motion:reduce) { .comparison-image-button > span { transition:none; } }
</style>

<style>
.evidence-file-select-popper { min-width: min(480px, 92vw); }
.evidence-file-select-popper .evidence-option-label { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.evidence-zoom-dialog.el-dialog { display:flex; flex-direction:column; margin-top:5vh; margin-bottom:5vh; max-height:90vh; max-height:90dvh; }
.evidence-zoom-dialog :is(.el-dialog__header,.el-dialog__footer) { flex-shrink:0; }
.evidence-zoom-dialog .el-dialog__title { display:block; padding-right:28px; font-size:16px; line-height:1.75; overflow-wrap:anywhere; }
.evidence-zoom-dialog .el-dialog__body { min-height:0; max-height:70vh; max-height:70dvh; overflow:auto; overscroll-behavior:contain; }
</style>
