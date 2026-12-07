<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { api } from '../services/api.js';
import {
    BRIDGE_PRIMARY_FIELDS,
    BRIDGE_SECONDARY_FIELDS,
    TUNNEL_PRIMARY_FIELDS,
    TUNNEL_SECONDARY_FIELDS,
    assetTypeLabel,
    formatAssetFieldValue,
    serviceStatusLabel
} from '../constants/assetDictionary.js';
import { PASSABILITY, statusLabel, vehicleFields, vehicleSnapshot } from '../services/heavyAssessment.js';

const props = defineProps({ open:Boolean, asset:Object, vehicle:{type:Object,required:true}, scenarioId:String, saved:Object });
const emit = defineEmits(['close','saved','invalidated']);
const context = ref(null), assessment = ref(null), phase = ref('idle'), progress = ref(0), error = ref('');
const effectiveStatus = ref(''), reason = ref(''), discardPrompt = ref(false), rerunPrompt = ref(false);
const dialog = ref(), closeButton = ref();
let version = 0, controller, priorFocus, selectedVehicle;
const busy = computed(() => ['loading','running','saving'].includes(phase.value));
const asset = computed(() => context.value?.asset || assessment.value?.asset || props.asset || {});
const primarySchema = computed(() => asset.value.assetType === 'TUNNEL' ? TUNNEL_PRIMARY_FIELDS : BRIDGE_PRIMARY_FIELDS);
const secondarySchema = computed(() => asset.value.assetType === 'TUNNEL' ? TUNNEL_SECONDARY_FIELDS : BRIDGE_SECONDARY_FIELDS);
const primaryParameters = computed(() => {
    const raw = asset.value.detail || {};
    return primarySchema.value.map(([key, label]) => [key, label, formatAssetFieldValue(key, raw[key])]);
});
const secondaryParameters = computed(() => {
    const raw = asset.value.detail || {};
    return secondarySchema.value.map(([key, label]) => ({
        key,
        label,
        value: formatAssetFieldValue(key, raw[key]),
        filled: raw[key] != null && raw[key] !== ''
    }));
});
const filledSecondaryCount = computed(() => secondaryParameters.value.filter((item) => item.filled).length);
const manual = computed(() => assessment.value && effectiveStatus.value !== assessment.value.algorithmStatus);
const dirty = computed(() => assessment.value && (!assessment.value.savedAssessmentId
    || effectiveStatus.value !== assessment.value.effectiveStatus || (manual.value ? reason.value.trim() : '') !== (assessment.value.overrideReason || '')));
const phaseLabel = computed(() => ({loading:'正在读取设施档案',running:'正在执行限载限界规则判定',saving:'正在保存评估结果',done:'评估已完成',saved:'结果已保存',idle:'参数已就绪',failed:'操作失败'})[phase.value]);
function requestClose() {
    if (busy.value) return;
    if (dirty.value) { discardPrompt.value=true; return; }
    emit('close');
}
function keydown(event) {
    if (!props.open) return;
    if (event.key === 'Escape') { event.preventDefault(); requestClose(); }
    if (event.key !== 'Tab' || !dialog.value) return;
    const items = [...dialog.value.querySelectorAll('button,input,select,textarea')].filter(el => !el.disabled);
    const first=items[0],last=items.at(-1);
    if (event.shiftKey && document.activeElement===first) { event.preventDefault(); last?.focus(); }
    else if (!event.shiftKey && document.activeElement===last) { event.preventDefault(); first?.focus(); }
}
watch(() => props.open, async open => {
    const session=++version; controller?.abort();
    if (!open) { document.removeEventListener('keydown',keydown); priorFocus?.focus(); return; }
    priorFocus=document.activeElement; document.addEventListener('keydown',keydown);
    selectedVehicle=vehicleSnapshot(props.vehicle);
    controller=new AbortController(); context.value=null; assessment.value=null; error.value='';
    discardPrompt.value=false; rerunPrompt.value=false; phase.value='loading'; progress.value=15;
    await nextTick(); closeButton.value?.focus();
    try {
        const data=await api('/heavy/assets/'+props.asset.id+'/context',{signal:controller.signal});
        if(session!==version)return;
        context.value=data;
        if(props.saved && props.saved.assetVersion===data.assetVersion) {
            assessment.value=JSON.parse(JSON.stringify(props.saved));
            effectiveStatus.value=assessment.value.effectiveStatus;
            reason.value=assessment.value.overrideReason || '';
            phase.value='saved'; progress.value=100;
        } else {
            if(props.saved)emit('invalidated',props.asset.id);
            phase.value='idle'; progress.value=0;
        }
    } catch(e) { if(session===version && e.name!=='AbortError') { error.value=e.message; phase.value='failed'; progress.value=0; } }
});
function start() {
    if(busy.value||!context.value)return;
    if(assessment.value && (manual.value||dirty.value)) { rerunPrompt.value=true; return; }
    run(false);
}
async function run(keepOverride) {
    const session=version, previousStatus=effectiveStatus.value, previousReason=reason.value;
    const hadManual=manual.value;
    rerunPrompt.value=false; error.value=''; phase.value='running'; progress.value=45;
    try {
        const data=await api('/heavy/assets/'+props.asset.id+'/assess',{method:'POST',signal:controller.signal,
            body:JSON.stringify({vehicle:selectedVehicle,scenarioId:props.scenarioId})});
        if(session!==version)return;
        assessment.value=data; context.value={asset:data.asset,assetVersion:data.assetVersion};
        effectiveStatus.value=keepOverride&&hadManual ? previousStatus : data.algorithmStatus;
        reason.value=keepOverride&&hadManual ? previousReason : '';
        phase.value='done'; progress.value=100;
    } catch(e) { if(session===version && e.name!=='AbortError') { error.value=e.message; phase.value='failed'; progress.value=0; } }
}
async function save() {
    if(!assessment.value||busy.value)return;
    if(manual.value && !reason.value.trim()) { error.value='人工调整请填写理由'; return; }
    const session=version; phase.value='saving'; error.value='';
    try {
        const saved=await api('/heavy/assessment-saves',{method:'POST',signal:controller.signal,body:JSON.stringify({
            draftToken:assessment.value.draftToken, savedAssessmentId:assessment.value.savedAssessmentId,
            scenarioId:props.scenarioId,vehicle:selectedVehicle,
            overrideStatus:manual.value?effectiveStatus.value:null,overrideReason:reason.value.trim()
        })});
        if(session!==version)return;
        assessment.value=saved; phase.value='saved'; emit('saved',saved); emit('close');
    } catch(e) { if(session===version && e.name!=='AbortError') { error.value=e.message; phase.value='done'; } }
}
function restore() { effectiveStatus.value=assessment.value.algorithmStatus; reason.value=''; }
onBeforeUnmount(() => { version++; controller?.abort(); document.removeEventListener('keydown',keydown); });
</script>

<template>
<Teleport to="body"><div v-if="open" class="unified-modal-overlay" @click.self="requestClose">
  <section ref="dialog" class="unified-modal heavy-assessment-dialog" role="dialog" aria-modal="true" aria-labelledby="heavy-assessment-title">
    <header class="unified-modal-head">
      <div class="unified-modal-title">
        <strong id="heavy-assessment-title">{{ asset.assetName }} · 通行评估</strong>
        <span class="status-pill" :class="asset.assetType === 'TUNNEL' ? 'is-tunnel' : 'is-bridge'">{{ assetTypeLabel(asset.assetType) }}</span>
        <span class="status-pill is-ok">规则判定 · 限载限界校核</span>
      </div>
      <button ref="closeButton" class="unified-modal-close" :disabled="busy" aria-label="关闭通行评估弹窗" @click="requestClose">×</button>
    </header>
    <div class="unified-modal-body">
      <p class="assessment-rule-note">依据桥梁限载/桥面宽与隧道净空参数执行确定性规则校核，支持人工复核调整并保存。</p>
      <div class="assessment-parameter-columns">
        <section><h3>本次重车参数</h3><p>{{ selectedVehicle?.profileName }}</p><dl><template v-for="[key,label,unit] in vehicleFields" :key="key"><dt>{{ label }}</dt><dd>{{ selectedVehicle?.[key] }} {{ unit }}</dd></template></dl></section>
        <section><h3>{{ asset.assetType==='BRIDGE'?'桥梁':'隧道' }}核心参数</h3><p>{{ asset.assetCode || '读取中…' }}</p><dl>
          <dt>服务状态</dt><dd>{{ serviceStatusLabel(asset.serviceStatus) }}</dd>
          <dt>建成年份</dt><dd>{{ asset.constructionYear || '--' }}</dd>
          <dt>道路等级</dt><dd>{{ asset.roadClass || '--' }}</dd>
          <dt>设计速度</dt><dd>{{ asset.designSpeedKmh != null ? `${asset.designSpeedKmh} km/h` : '--' }}</dd>
          <dt>车道数</dt><dd>{{ asset.laneCount != null ? asset.laneCount : '--' }}</dd>
          <template v-for="[key,label,val] in primaryParameters" :key="key"><dt>{{ label }}</dt><dd>{{ val }}</dd></template>
        </dl>
        <details v-if="secondaryParameters.length" class="unified-secondary-details assessment-secondary">
          <summary><span>更多专业参数（二级字段）</span><small>已填 {{ filledSecondaryCount }} / {{ secondaryParameters.length }} 项</small></summary>
          <dl><template v-for="item in secondaryParameters" :key="item.key"><dt>{{ item.label }}</dt><dd>{{ item.value }}</dd></template></dl>
        </details>
        </section>
      </div>
      <section class="assessment-progress-section"><div><strong>{{ phaseLabel }}</strong><span>{{ progress }}%</span></div><progress :value="progress" max="100" :aria-label="phaseLabel"></progress><small>读取参数 → 限载限界规则校核 → 查看结论 → 保存；进度按实际请求阶段更新。</small></section>
      <section v-if="assessment" class="assessment-conclusion">
        <div><span>规则判定结论</span><strong :class="'pass-status-'+assessment.algorithmStatus">{{ statusLabel(assessment.algorithmStatus) }}</strong><small>{{ assessment.evaluatedAt?.replace('T',' ').slice(0,19) }} UTC</small></div>
        <p>{{ assessment.explanation }}</p>
        <p v-if="assessment.recommendedAction" class="assessment-action">处置建议：{{ assessment.recommendedAction }}</p>
        <div class="assessment-manual-controls"><label>当前有效状态<select v-model="effectiveStatus" :disabled="busy" aria-label="当前有效通行状态"><option v-for="s in PASSABILITY" :key="s.key" :value="s.key">{{ s.label }}</option></select></label><button class="unified-modal-btn" :disabled="busy" @click="restore">恢复规则结论</button></div>
        <label v-if="manual" class="assessment-reason">人工调整理由<textarea v-model="reason" :disabled="busy" maxlength="500" rows="2" placeholder="填写本次任务下调整状态的理由"></textarea></label>
        <p class="assessment-effective">保存后生效：<strong :class="'pass-status-'+effectiveStatus">{{ statusLabel(effectiveStatus) }}</strong> · {{ manual?'人工调整':'规则判定' }}<span v-if="dirty"> · 尚未保存</span></p>
      </section>
      <p v-if="error" class="assessment-error" role="alert">{{ error }}</p>
      <div v-if="rerunPrompt" class="assessment-confirm" role="alert"><p>重新评估将按当前设施与车辆参数重新计算。如何处理当前人工调整及未保存结果？</p><button class="unified-modal-btn" @click="run(false)">重新计算并清除调整</button><button v-if="manual" class="unified-modal-btn" @click="run(true)">重新计算并保留调整</button><button class="unified-modal-btn" @click="rerunPrompt=false">取消</button></div>
      <div v-if="discardPrompt" class="assessment-confirm" role="alert"><p>当前结果或调整尚未保存，是否放弃？</p><button class="unified-modal-btn" @click="discardPrompt=false">继续编辑</button><button class="unified-modal-btn" @click="$emit('close')">放弃并关闭</button></div>
    </div>
    <footer class="unified-modal-foot"><span>{{ assessment?.savedAssessmentId ? '已保存记录 #'+assessment.savedAssessmentId : '保存后才同步清单与地图' }}</span><button class="unified-modal-btn" :disabled="busy" @click="requestClose">返回</button><button class="unified-modal-btn" :disabled="busy||!context" @click="start">{{ assessment?'重新评估':'开始评估' }}</button><button class="unified-modal-btn is-primary" :disabled="busy||!assessment||!dirty" @click="save">{{ phase==='saving'?'保存中…':'保存结果' }}</button></footer>
  </section>
</div></Teleport>
</template>

<style>
.heavy-assessment-dialog { width:min(900px,calc(100vw - 48px)); }
.assessment-rule-note { font-size:12px; color:#8fb7cc; margin:0; line-height:1.6; }
.assessment-parameter-columns { display:grid; grid-template-columns:1fr 1.25fr; gap:14px; }
.assessment-parameter-columns > section { border:1px solid #24415a; border-radius:4px; padding:13px; background:#051625; }
.assessment-parameter-columns h3 { font-size:14px; color:#b8deed; font-weight:500; margin:0; }
.assessment-parameter-columns p { font-size:12px; color:#718fa8; margin:8px 0 12px; }
.assessment-parameter-columns dl { display:grid; grid-template-columns:minmax(108px,1fr) minmax(60px,1fr); gap:8px 10px; margin:0; font-size:12px; }
.assessment-parameter-columns dt { color:#6f96ae; }
.assessment-parameter-columns dd { margin:0; color:#b9d4e3; overflow-wrap:anywhere; }
.assessment-secondary { margin-top:10px; }
.assessment-secondary dl { padding:10px; border-top:1px solid #1c3d54; }
.assessment-progress-section { margin-top:2px; }
.assessment-progress-section div { display:flex; justify-content:space-between; font-size:12px; }
.assessment-progress-section strong { font-weight:500; }
.assessment-progress-section progress { width:100%; height:8px; margin:8px 0; accent-color:#46bed6; }
.assessment-progress-section small { font-size:11px; color:#6d91aa; }
.assessment-conclusion { padding:14px; border:1px solid #2c5168; border-radius:4px; background:#0c2638; }
.assessment-conclusion > div:first-child { display:flex; gap:15px; align-items:center; font-size:12px; }
.assessment-conclusion small { color:#6d91a9; font-size:11px; margin-left:auto; }
.assessment-conclusion > p { font-size:12px; color:#9ec0d4; line-height:1.65; margin:8px 0; }
.assessment-action { color:#7ce2f5 !important; }
.assessment-manual-controls { display:flex; gap:14px; align-items:flex-end; }
.assessment-manual-controls label { font-size:12px; flex:1; }
.assessment-manual-controls select,.assessment-reason textarea { display:block; width:100%; box-sizing:border-box; background:#041725; color:#b8d5e6; padding:8px; border:1px solid #34536b; margin-top:6px; }
.assessment-reason { display:block; font-size:12px; margin-top:12px; }
.assessment-error { color:#ff9da9; font-size:12px; margin:0; }
.assessment-confirm { padding:12px; background:#392d1e; border:1px solid #756044; border-radius:4px; font-size:12px; }
.assessment-confirm button { margin:5px 8px 0 0; }
.assessment-confirm p { margin:0 0 7px; }
.heavy-assessment-dialog :focus-visible { outline:2px solid #45d4ee; outline-offset:2px; }
</style>
