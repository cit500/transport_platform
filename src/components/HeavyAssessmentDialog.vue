<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue';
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

const EDITABLE_VEHICLE_ORDER = [
    ['grossWeightTon', '总车重', 't', '0.5'],
    ['vehicleLengthM', '长度', 'm', '0.1'],
    ['vehicleWidthM', '宽度', 'm', '0.1'],
    ['vehicleHeightM', '高度', 'm', '0.1'],
    ['axleCount', '轴数', '轴', '1'],
    ['plannedSpeedKmh', '计划速度', 'km/h', '1']
];

const props = defineProps({ open: Boolean, asset: Object, vehicle: { type: Object, required: true }, scenarioId: String, saved: Object });
const emit = defineEmits(['close', 'saved', 'invalidated']);

const context = ref(null), assessment = ref(null), phase = ref('idle'), progress = ref(0), error = ref('');
const effectiveStatus = ref(''), discardPrompt = ref(false), rerunPrompt = ref(false);
const dialog = ref(), closeButton = ref();
const editableVehicle = reactive({
    grossWeightTon: '',
    vehicleLengthM: '',
    vehicleWidthM: '',
    vehicleHeightM: '',
    axleCount: '',
    plannedSpeedKmh: ''
});

let version = 0, controller, priorFocus;
const busy = computed(() => ['loading', 'running', 'saving'].includes(phase.value));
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

function syncVehicleInputs(src) {
    const base = src || {};
    for (const [key] of vehicleFields) {
        editableVehicle[key] = base[key] != null && base[key] !== '' ? Number(base[key]) : '';
    }
}

const vehicleValidationError = computed(() => {
    for (const [key, label] of EDITABLE_VEHICLE_ORDER) {
        const val = Number(editableVehicle[key]);
        if (!Number.isFinite(val) || val <= 0) return `${label}必须为大于 0 的数字`;
        if (key === 'axleCount' && !Number.isInteger(val)) return '轴数必须为正整数';
    }
    return '';
});

const currentVehicleSnapshot = computed(() => vehicleSnapshot({
    profileName: props.vehicle?.profileName || '本次车辆',
    ...editableVehicle
}));

const differsFromDefaultVehicle = computed(() =>
    vehicleFields.some(([key]) => Number(editableVehicle[key]) !== Number(props.vehicle?.[key]))
);

const vehicleModifiedAfterAssess = computed(() => {
    if (!assessment.value?.vehicle) return false;
    return vehicleFields.some(([key]) => Number(editableVehicle[key]) !== Number(assessment.value.vehicle[key]));
});

const manual = computed(() => Boolean(assessment.value && effectiveStatus.value !== assessment.value.algorithmStatus));
const dirty = computed(() => Boolean(
    assessment.value && !vehicleModifiedAfterAssess.value
    && (!assessment.value.savedAssessmentId || effectiveStatus.value !== assessment.value.effectiveStatus)
));
const phaseLabel = computed(() => ({
    loading: '正在读取设施档案',
    running: '正在计算通行状态',
    saving: '正在保存评估结果',
    done: '评估完成',
    saved: '已保存',
    idle: '参数就绪',
    failed: '操作失败'
})[phase.value]);

function requestClose() {
    if (busy.value) return;
    if (dirty.value) { discardPrompt.value = true; return; }
    emit('close');
}
function keydown(event) {
    if (!props.open) return;
    if (event.key === 'Escape') { event.preventDefault(); requestClose(); }
    if (event.key !== 'Tab' || !dialog.value) return;
    const items = [...dialog.value.querySelectorAll('button,input,select,textarea')].filter((el) => !el.disabled);
    const first = items[0], last = items.at(-1);
    if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus(); }
    else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus(); }
}

watch(() => props.open, async (open) => {
    const session = ++version;
    controller?.abort();
    if (!open) { document.removeEventListener('keydown', keydown); priorFocus?.focus(); return; }
    priorFocus = document.activeElement;
    document.addEventListener('keydown', keydown);
    controller = new AbortController();
    context.value = null;
    assessment.value = null;
    error.value = '';
    discardPrompt.value = false;
    rerunPrompt.value = false;
    phase.value = 'loading';
    progress.value = 15;
    syncVehicleInputs(props.vehicle);
    await nextTick();
    closeButton.value?.focus();
    try {
        const data = await api('/heavy/assets/' + props.asset.id + '/context', { signal: controller.signal });
        if (session !== version) return;
        context.value = data;
        if (props.saved && props.saved.assetVersion === data.assetVersion) {
            assessment.value = JSON.parse(JSON.stringify(props.saved));
            effectiveStatus.value = assessment.value.effectiveStatus;
            syncVehicleInputs(assessment.value.vehicle || props.vehicle);
            phase.value = 'saved';
            progress.value = 100;
        } else {
            if (props.saved) emit('invalidated', props.asset.id);
            phase.value = 'idle';
            progress.value = 0;
        }
    } catch (e) {
        if (session === version && e.name !== 'AbortError') {
            error.value = e.message;
            phase.value = 'failed';
            progress.value = 0;
        }
    }
});

function start() {
    if (busy.value || !context.value) return;
    if (vehicleValidationError.value) { error.value = vehicleValidationError.value; return; }
    if (assessment.value && (manual.value || dirty.value)) { rerunPrompt.value = true; return; }
    run(false);
}

async function run(keepOverride) {
    if (vehicleValidationError.value) { error.value = vehicleValidationError.value; return; }
    const session = version, previousStatus = effectiveStatus.value, hadManual = manual.value;
    rerunPrompt.value = false;
    error.value = '';
    phase.value = 'running';
    progress.value = 45;
    try {
        const data = await api('/heavy/assets/' + props.asset.id + '/assess', {
            method: 'POST',
            signal: controller.signal,
            body: JSON.stringify({ vehicle: currentVehicleSnapshot.value, scenarioId: props.scenarioId })
        });
        if (session !== version) return;
        assessment.value = data;
        context.value = { asset: data.asset, assetVersion: data.assetVersion };
        effectiveStatus.value = keepOverride && hadManual ? previousStatus : data.algorithmStatus;
        phase.value = 'done';
        progress.value = 100;
    } catch (e) {
        if (session === version && e.name !== 'AbortError') {
            error.value = e.message;
            phase.value = 'failed';
            progress.value = 0;
        }
    }
}

async function save() {
    if (!assessment.value || busy.value || vehicleModifiedAfterAssess.value || vehicleValidationError.value) return;
    const session = version;
    phase.value = 'saving';
    error.value = '';
    try {
        const saved = await api('/heavy/assessment-saves', {
            method: 'POST',
            signal: controller.signal,
            body: JSON.stringify({
                draftToken: assessment.value.draftToken,
                savedAssessmentId: assessment.value.savedAssessmentId,
                scenarioId: props.scenarioId,
                vehicle: currentVehicleSnapshot.value,
                overrideStatus: manual.value ? effectiveStatus.value : null,
                overrideReason: manual.value ? '手动修改通行状态' : ''
            })
        });
        if (session !== version) return;
        assessment.value = saved;
        phase.value = 'saved';
        emit('saved', saved);
        emit('close');
    } catch (e) {
        if (session === version && e.name !== 'AbortError') {
            error.value = e.message;
            phase.value = 'done';
        }
    }
}

onBeforeUnmount(() => { version++; controller?.abort(); document.removeEventListener('keydown', keydown); });
</script>

<template>
<Teleport to="body">
  <div v-if="open" class="unified-modal-overlay" @click.self="requestClose">
    <section ref="dialog" class="unified-modal heavy-assessment-dialog" role="dialog" aria-modal="true" aria-labelledby="heavy-assessment-title">
      <header class="unified-modal-head">
        <div class="unified-modal-title">
          <strong id="heavy-assessment-title">{{ asset.assetName }} · 通行评估</strong>
          <span class="status-pill" :class="asset.assetType === 'TUNNEL' ? 'is-tunnel' : 'is-bridge'">{{ assetTypeLabel(asset.assetType) }}</span>
        </div>
        <button ref="closeButton" class="unified-modal-close" :disabled="busy" aria-label="关闭通行评估弹窗" @click="requestClose">×</button>
      </header>

      <div class="unified-modal-body">
        <div class="assessment-parameter-columns">
          <section class="assessment-col-card">
            <div class="assessment-col-head">
              <h3>{{ asset.assetType === 'TUNNEL' ? '隧道核心参数' : '桥梁核心参数' }}</h3>
              <span class="assessment-col-tag">{{ asset.assetCode || '读取中…' }}</span>
            </div>
            <dl class="assessment-kv-grid">
              <dt>服务状态</dt><dd>{{ serviceStatusLabel(asset.serviceStatus) }}</dd>
              <dt>建成年份</dt><dd>{{ asset.constructionYear || '--' }}</dd>
              <dt>道路等级</dt><dd>{{ asset.roadClass || '--' }}</dd>
              <dt>设计速度</dt><dd>{{ asset.designSpeedKmh != null ? `${asset.designSpeedKmh} km/h` : '--' }}</dd>
              <dt>车道数</dt><dd>{{ asset.laneCount != null ? asset.laneCount : '--' }}</dd>
              <template v-for="[key, label, val] in primaryParameters" :key="key">
                <dt>{{ label }}</dt><dd>{{ val }}</dd>
              </template>
            </dl>
            <details v-if="secondaryParameters.length" class="unified-secondary-details assessment-secondary">
              <summary><span>更多专业参数</span><small>已填 {{ filledSecondaryCount }} / {{ secondaryParameters.length }} 项</small></summary>
              <dl class="assessment-kv-grid">
                <template v-for="item in secondaryParameters" :key="item.key">
                  <dt>{{ item.label }}</dt><dd>{{ item.value }}</dd>
                </template>
              </dl>
            </details>
          </section>

          <section class="assessment-col-card">
            <div class="assessment-col-head">
              <h3>重车参数</h3>
              <div class="assessment-col-head-right">
                <span class="assessment-col-tag">{{ props.vehicle?.profileName || '默认方案' }}</span>
                <button v-if="differsFromDefaultVehicle" type="button" class="assessment-reset-btn" :disabled="busy" @click="syncVehicleInputs(props.vehicle)">恢复默认</button>
              </div>
            </div>
            <div class="assessment-vehicle-inputs">
              <label v-for="[key, label, unit, step] in EDITABLE_VEHICLE_ORDER" :key="key" class="assessment-input-cell">
                <span>{{ label }}<small v-if="unit">（{{ unit }}）</small></span>
                <input
                  v-model.number="editableVehicle[key]"
                  type="number"
                  :step="step"
                  min="0.01"
                  :disabled="busy"
                  :aria-label="label"
                />
              </label>
            </div>
            <p v-if="vehicleValidationError" class="assessment-inline-warn" role="alert">{{ vehicleValidationError }}</p>
            <p v-else-if="vehicleModifiedAfterAssess" class="assessment-inline-hint">重车参数已调整，请点击「重新评估」生效</p>
          </section>
        </div>

        <section class="assessment-progress-section">
          <div><strong>{{ phaseLabel }}</strong><span>{{ progress }}%</span></div>
          <progress :value="progress" max="100" :aria-label="phaseLabel"></progress>
        </section>

        <section v-if="assessment" class="assessment-conclusion">
          <div class="assessment-conclusion-head">
            <span class="assessment-conclusion-label">评估结论</span>
            <select
              v-model="effectiveStatus"
              :disabled="busy"
              aria-label="评估结论状态"
              :class="['assessment-status-select', 'is-' + effectiveStatus]"
            >
              <option v-for="s in PASSABILITY" :key="s.key" :value="s.key">{{ s.label }}</option>
            </select>
            <span v-if="vehicleModifiedAfterAssess" class="assessment-badge is-warn">参数已修改</span>
            <span v-else-if="dirty" class="assessment-badge is-dirty">尚未保存</span>
          </div>
          <p class="assessment-conclusion-text">{{ assessment.explanation }}</p>
          <p v-if="assessment.recommendedAction" class="assessment-action">处置建议：{{ assessment.recommendedAction }}</p>
        </section>

        <p v-if="error" class="assessment-error" role="alert">{{ error }}</p>
        <div v-if="rerunPrompt" class="assessment-confirm" role="alert">
          <p>重新评估将按当前重车参数重新计算，是否覆盖当前修改？</p>
          <button class="unified-modal-btn" @click="run(false)">重新计算并覆盖</button>
          <button v-if="manual" class="unified-modal-btn" @click="run(true)">重新计算并保留状态</button>
          <button class="unified-modal-btn" @click="rerunPrompt = false">取消</button>
        </div>
        <div v-if="discardPrompt" class="assessment-confirm" role="alert">
          <p>当前评估结果尚未保存，是否放弃？</p>
          <button class="unified-modal-btn" @click="discardPrompt = false">继续编辑</button>
          <button class="unified-modal-btn" @click="$emit('close')">放弃并关闭</button>
        </div>
      </div>

      <footer class="unified-modal-foot">
        <span>{{ assessment?.savedAssessmentId ? '已保存记录 #' + assessment.savedAssessmentId : '保存后同步至清单与地图' }}</span>
        <button class="unified-modal-btn" :disabled="busy" @click="requestClose">返回</button>
        <button class="unified-modal-btn" :disabled="busy || !context || Boolean(vehicleValidationError)" @click="start">{{ assessment ? '重新评估' : '开始评估' }}</button>
        <button class="unified-modal-btn is-primary" :disabled="busy || !assessment || !dirty || vehicleModifiedAfterAssess || Boolean(vehicleValidationError)" @click="save">
          {{ phase === 'saving' ? '保存中…' : '保存结果' }}
        </button>
      </footer>
    </section>
  </div>
</Teleport>
</template>

<style>
.heavy-assessment-dialog {
  width: min(960px, calc(100vw - 48px));
  background: linear-gradient(155deg, rgba(10, 34, 54, 0.96), rgba(4, 18, 34, 0.98));
  border: 1px solid rgba(67, 217, 255, 0.44);
  box-shadow: 0 24px 68px rgba(0, 0, 0, 0.78), inset 0 1px 0 rgba(125, 224, 255, 0.16);
}
.heavy-assessment-dialog .unified-modal-head {
  padding: 15px 22px;
  background: linear-gradient(95deg, rgba(16, 62, 92, 0.85), rgba(7, 30, 52, 0.85));
  border-bottom-color: rgba(67, 217, 255, 0.28);
}
.heavy-assessment-dialog .unified-modal-title strong {
  font-size: 19px;
  font-weight: 600;
  color: #eef9ff;
}
.heavy-assessment-dialog .unified-modal-title .status-pill {
  font-size: 13px;
  padding: 3px 10px;
}
.heavy-assessment-dialog .unified-modal-body {
  padding: 18px 22px;
  gap: 15px;
}
.assessment-parameter-columns {
  display: grid;
  grid-template-columns: 1.08fr 1fr;
  gap: 16px;
}
.assessment-col-card {
  border: 1px solid rgba(56, 189, 248, 0.24);
  border-radius: 6px;
  padding: 15px 16px;
  background: rgba(6, 24, 42, 0.72);
  display: flex;
  flex-direction: column;
}
.assessment-col-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 10px;
  margin-bottom: 12px;
  border-bottom: 1px solid rgba(56, 189, 248, 0.18);
}
.assessment-col-head h3 {
  margin: 0;
  padding-left: 10px;
  border-left: 3px solid #43d9ff;
  font-size: 17px;
  font-weight: 600;
  color: #e9f8ff;
  letter-spacing: 0.03em;
}
.assessment-col-head-right {
  display: flex;
  align-items: center;
  gap: 8px;
}
.assessment-col-tag {
  font-size: 13px;
  color: #88b5cf;
  background: rgba(14, 52, 80, 0.65);
  border: 1px solid rgba(56, 189, 248, 0.22);
  border-radius: 4px;
  padding: 2px 8px;
}
.assessment-reset-btn {
  border: 1px solid rgba(56, 217, 245, 0.36);
  border-radius: 4px;
  background: rgba(13, 56, 84, 0.65);
  color: #8fe8ff;
  font-size: 12px;
  padding: 3px 8px;
  cursor: pointer;
}
.assessment-reset-btn:hover:not(:disabled) {
  background: rgba(20, 82, 120, 0.85);
  color: #ffffff;
}
.assessment-kv-grid {
  display: grid;
  grid-template-columns: minmax(98px, auto) minmax(0, 1fr);
  gap: 9px 14px;
  margin: 0;
  font-size: 14px;
}
.assessment-kv-grid dt {
  color: #83a8c1;
}
.assessment-kv-grid dd {
  margin: 0;
  color: #e2f2fc;
  font-weight: 500;
  overflow-wrap: anywhere;
}
.assessment-secondary {
  margin-top: 12px;
}
.assessment-secondary summary {
  font-size: 14px;
  padding: 8px 10px;
}
.assessment-secondary summary small {
  font-size: 12px;
}
.assessment-secondary dl {
  padding: 10px 12px;
  border-top: 1px solid #1c3d54;
}
.assessment-vehicle-inputs {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.assessment-input-cell {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.assessment-input-cell span {
  font-size: 14px;
  color: #9ec0d6;
}
.assessment-input-cell small {
  font-size: 12px;
  color: #7198b3;
}
.assessment-input-cell input {
  width: 100%;
  height: 38px;
  box-sizing: border-box;
  padding: 0 11px;
  border: 1px solid rgba(56, 189, 248, 0.32);
  border-radius: 5px;
  background: rgba(4, 21, 38, 0.9);
  color: #f0f9ff;
  font-size: 15px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.assessment-input-cell input:focus {
  border-color: #45d4ee;
  box-shadow: 0 0 0 2px rgba(69, 212, 238, 0.18);
  outline: none;
}
.assessment-inline-warn {
  margin: 10px 0 0;
  font-size: 13px;
  color: #ff9da9;
}
.assessment-inline-hint {
  margin: 10px 0 0;
  font-size: 13px;
  color: #f6c85f;
}
.assessment-progress-section {
  margin-top: 2px;
}
.assessment-progress-section div {
  display: flex;
  justify-content: space-between;
  font-size: 14px;
  color: #b8daee;
}
.assessment-progress-section strong {
  font-weight: 500;
}
.assessment-progress-section progress {
  width: 100%;
  height: 8px;
  margin-top: 7px;
  accent-color: #46bed6;
}
.assessment-conclusion {
  padding: 15px 18px;
  border: 1px solid rgba(56, 189, 248, 0.34);
  border-radius: 6px;
  background: rgba(9, 34, 54, 0.78);
}
.assessment-conclusion-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.assessment-conclusion-label {
  font-size: 16px;
  font-weight: 600;
  color: #e8f7ff;
}
.assessment-status-select {
  height: 36px;
  padding: 0 12px;
  border-radius: 5px;
  border: 1px solid rgba(56, 189, 248, 0.45);
  background: rgba(4, 22, 38, 0.94);
  font-size: 15px;
  font-weight: 600;
  cursor: pointer;
}
.assessment-status-select.is-PASS { color: #35da87; border-color: rgba(53, 218, 135, 0.55); }
.assessment-status-select.is-CONDITIONAL { color: #f6c85f; border-color: rgba(246, 200, 95, 0.6); }
.assessment-status-select.is-BLOCKED { color: #ff6b7a; border-color: rgba(255, 107, 122, 0.6); }
.assessment-status-select.is-PENDING_DATA { color: #a9c4d8; }
.assessment-badge {
  margin-left: auto;
  font-size: 13px;
  padding: 2px 9px;
  border-radius: 4px;
}
.assessment-badge.is-dirty {
  color: #7ee7ff;
  background: rgba(20, 96, 121, 0.45);
  border: 1px solid rgba(67, 217, 255, 0.36);
}
.assessment-badge.is-warn {
  color: #f6c85f;
  background: rgba(120, 88, 22, 0.36);
  border: 1px solid rgba(246, 200, 95, 0.45);
}
.assessment-conclusion-text {
  font-size: 15px;
  color: #d6ecf8;
  line-height: 1.65;
  margin: 12px 0 0;
}
.assessment-action {
  font-size: 14px;
  color: #7ce2f5 !important;
  line-height: 1.55;
  margin: 8px 0 0;
}
.assessment-error {
  color: #ff9da9;
  font-size: 14px;
  margin: 0;
}
.assessment-confirm {
  padding: 13px 15px;
  background: rgba(64, 46, 24, 0.86);
  border: 1px solid #8a6d45;
  border-radius: 5px;
  font-size: 14px;
}
.assessment-confirm button {
  margin: 6px 8px 0 0;
}
.assessment-confirm p {
  margin: 0 0 8px;
}
.heavy-assessment-dialog .unified-modal-foot {
  padding: 13px 22px;
  gap: 10px;
}
.heavy-assessment-dialog .unified-modal-foot > span {
  font-size: 13px;
}
.heavy-assessment-dialog .unified-modal-foot .unified-modal-btn {
  height: 38px;
  padding: 0 18px;
  font-size: 14px;
}
.heavy-assessment-dialog :focus-visible {
  outline: 2px solid #45d4ee;
  outline-offset: 2px;
}
</style>
