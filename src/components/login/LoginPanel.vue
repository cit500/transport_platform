<script setup>
import { computed, nextTick, ref } from 'vue'

// authenticate 必须在服务端确认登录并建立会话后才 resolve，失败时 reject。
const props = defineProps({
  authenticate: { type: Function, required: true },
  allowEmpty: { type: Boolean, default: false },
  resetHint: { type: String, default: '请联系平台管理员重置密码。' }
})
const emit = defineEmits(['authenticated'])
const day = ref(false)
const switchTo = computed(() => day.value ? '夜间模式' : '日间模式')
const dialog = ref(null)
const topic = ref('')
const detail = ref('')
const busy = ref(false)
const visible = ref(false)
const account = ref('')
const password = ref('')
const remember = ref(false)
const canRemember = ref(true)
const notice = ref('')
const invalid = ref('')
const usernameInput = ref(null)
const passwordInput = ref(null)
const storageKey = 'plant-v2:remembered-account'

try {
  account.value = localStorage.getItem(storageKey) || ''
  remember.value = Boolean(account.value)
} catch {
  canRemember.value = false
}

function removeSavedAccount() {
  if (remember.value) return
  try { localStorage.removeItem(storageKey) }
  catch { notice.value = '无法清除已记住的账号，请检查浏览器存储设置。' }
}

async function explain(title, message) {
  topic.value = title
  detail.value = message
  await nextTick()
  dialog.value?.showModal()
}

function clearNotice() {
  notice.value = ''
  invalid.value = ''
}

async function submit() {
  if (busy.value) return
  clearNotice()
  const username = account.value.trim()
  if (!props.allowEmpty && (!username || !password.value)) {
    invalid.value = username ? 'password' : 'account'
    notice.value = username ? '请输入密码' : '请输入账号'
    const field = username ? passwordInput : usernameInput
    field.value?.focus()
    return
  }
  if (typeof props.authenticate !== 'function') {
    notice.value = '登录服务尚未配置'
    return
  }
  busy.value = true
  visible.value = false
  try {
    await props.authenticate({ username, password: password.value })
  } catch (error) {
    notice.value = error?.status === 401 ? '账号或密码错误' : '登录失败，请稍后重试'
    return
  } finally {
    password.value = ''
    busy.value = false
  }
  if (remember.value && username) {
    try { localStorage.setItem(storageKey, username) }
    catch { canRemember.value = false }
  }
  emit('authenticated')
}
</script>

<template>
<div class="login-shell" :class="{ day }">
  <svg width="0" height="0" aria-hidden="true" style="position:absolute">
    <defs>
      <linearGradient id="cq-login-tower" x1="0" y1="0" x2=".8" y2="1">
        <stop stop-color="var(--logo-a)"/><stop offset="1" stop-color="var(--logo-b)"/>
      </linearGradient>
      <linearGradient id="cq-login-river" x1="0" y1=".2" x2="1" y2=".8">
        <stop stop-color="var(--logo-b)"/><stop offset="1" stop-color="var(--logo-c)"/>
      </linearGradient>
      <symbol id="cq-login-bridge" viewBox="0 0 100 76">
        <g stroke="none">
          <path fill="url(#cq-login-tower)" d="M36 48Q44 4 47 1Q51 5 56 44L50 44 46 23 42 46Z"/>
          <path fill="url(#cq-login-river)" d="M1 57Q49 31 99 48Q56 41 5 66ZM15 70Q42 49 92 52Q54 56 35 73Z"/>
        </g>
        <path stroke="url(#cq-login-tower)" stroke-width="2.3" d="M5 54 46 10 95 46M17 51 46 15 82 44M28 48 46 20 69 43"/>
      </symbol>
      <linearGradient id="cq-login-mist" x1="0" y1="0" x2="0" y2="1">
        <stop stop-color="currentColor" stop-opacity=".34"/><stop offset="1" stop-color="currentColor" stop-opacity=".02"/>
      </linearGradient>
      <symbol id="cq-login-tide" viewBox="0 0 900 100" preserveAspectRatio="none">
        <path d="M0 12C200 0 304 130 571 61S784 60 900 28V100H0Z" fill="url(#cq-login-mist)" stroke="none"/>
        <path d="M0 63C290 -20 371 140 651 53Q790 5 900 14V100H0Z" fill="url(#cq-login-mist)" stroke="none"/>
        <g stroke-width="1.2" opacity=".68">
          <path d="M0 12C200 0 304 130 571 61S784 60 900 28"/>
          <path d="M0 63C290 -20 371 140 651 53Q790 5 900 14"/>
        </g>
        <g stroke-width=".65" opacity=".52">
          <path v-for="i in 17" :key="i" :d="'M0 '+(12+3*i)+' C200 '+(1+1.5*i)+' 310 '+(130-i)+' 565 '+(61+i)+' S803 '+(60-3*i)+' 900 '+(28-i)"/>
        </g>
      </symbol>
    </defs>
  </svg>
  <main class="page">
    <div class="scene" aria-hidden="true">
      <img alt="" src="./assets/chongqing-night.jpg">
      <img class="sunny" alt="" src="./assets/chongqing-day.jpg">
    </div>
    <header class="brand">
      <svg class="mark" aria-hidden="true"><use :href="'#cq-login-bridge'"/></svg>
      <div class="wordmark">
        <h1>交通网络多灾韧性评价可视化平台</h1>
        <p class="tagline">桥隧管理<i></i>通行评估<i></i>灾害研判<i></i>韧性分析</p>
      </div>
    </header>
    <button class="switch" type="button" @click="day = !day" :aria-label="'切换到' + switchTo">
      <svg viewBox="0 0 24 24" aria-hidden="true" class="sun"><circle cx="12" cy="12" r="4.6"/><path d="M12 1v2m0 18v2M1 12h2m18 0h2M4 4l1.6 1.6M18.4 18.4 20 20M4 20l1.6-1.6M18.4 5.6 20 4"/></svg>
      <svg viewBox="0 0 24 24" aria-hidden="true" class="moon"><path d="M21 14A9.5 9.5 0 0 1 10 3a9.4 9.4 0 1 0 11 11Z"/></svg>
      <span>{{ switchTo }}</span>
    </button>
    <div class="scene" style="z-index:-2" id="cq-login-modules" role="group" aria-label="平台功能">
      <button class="pin" @click="explain($event.currentTarget.textContent.trim(), $event.currentTarget.dataset.info)" type="button" style="--x:12%;--y:54.5%;--stem:7vh" data-info="设置地震或泥石流场景，查看桥梁、隧道的受损概率及受影响路段。">
        <span class="callout"><svg class="symbol" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2 3 6v6c0 5 6 9 9 10 3-1 9-5 9-10V6Z"/><path d="M6 12h3l2-4 2 8 2-4h3"/></svg>灾害风险评估</span>
        <span class="leader"></span>
      </button>
      <button class="pin" @click="explain($event.currentTarget.textContent.trim(), $event.currentTarget.dataset.info)" type="button" style="--x:42%;--y:62.7%;--stem:8vh;--delay:-1.2s" data-info="输入起点和终点，规划重车通行路线，逐一检查沿线桥隧的限载与限界要求。">
        <span class="callout"><svg class="symbol" viewBox="0 0 24 24" aria-hidden="true"><path d="M3 17H1V5h13v12H8m6-9h5l4 5v4h-2m-5 0h-2"/><circle cx="5.5" cy="17" r="2.5"/><circle cx="18.5" cy="17" r="2.5"/></svg>重车通行评估</span>
        <span class="leader"></span>
      </button>
      <button class="pin" @click="explain($event.currentTarget.textContent.trim(), $event.currentTarget.dataset.info)" type="button" style="--x:44%;--y:46%;--stem:8vh;--delay:-2.4s" data-info="对比正常、灾后和恢复阶段的路网可达性，查看区域韧性指标及功能恢复曲线。">
        <span class="callout"><svg class="symbol" viewBox="0 0 24 24" aria-hidden="true"><circle cx="5" cy="16" r="2.5"/><circle cx="12" cy="6" r="2.5"/><circle cx="19" cy="17" r="2.5"/><path d="m6.5 14 4-6m3 .2 4 6.5m-10 1.5 9 .6"/></svg>路网韧性评估</span>
        <span class="leader"></span>
      </button>
    </div>
    <section class="panel" aria-labelledby="cq-login-heading">
      <svg class="mark" aria-hidden="true"><use :href="'#cq-login-bridge'"/></svg>
      <h2 id="cq-login-heading" class="welcome">欢迎登录</h2>
      <form @submit.prevent="submit" @input="clearNotice" :aria-busy="busy" novalidate>
        <label class="field">
          <svg class="symbol" aria-hidden="true" viewBox="0 0 24 24"><circle cx="12" cy="7.2" r="4.4"/><path d="M3.2 21v-1.1c0-4 3.8-6.2 8.8-6.2s8.8 2.2 8.8 6.2V21"/></svg>
          <input ref="usernameInput" v-model="account" :disabled="busy" :aria-invalid="invalid === 'account'" autocomplete="username" aria-label="账号" placeholder="请输入账号" maxlength="80" required spellcheck="false">
        </label>
        <div class="field">
          <svg class="symbol" aria-hidden="true" viewBox="0 0 24 24"><rect x="4" y="10" width="16" height="12" rx="2.5"/><path d="M7 10V7a5 5 0 1 1 10 0v3m-5 5v2.6"/></svg>
          <input ref="passwordInput" v-model="password" :disabled="busy" :aria-invalid="invalid === 'password'" autocomplete="current-password" aria-label="密码" :type="visible ? 'text' : 'password'" placeholder="请输入密码" required>
          <button class="eye" type="button" @click="visible = !visible" :disabled="busy" :aria-label="visible ? '隐藏密码' : '显示密码'" :aria-pressed="visible">
            <svg class="symbol" viewBox="0 0 24 24" aria-hidden="true"><path d="M1.5 12S5.3 5.5 12 5.5 22.5 12 22.5 12 18.7 18.5 12 18.5 1.5 12 1.5 12Z"/><circle cx="12" cy="12" r="3"/><path class="slash" d="M3 21 21 3"/></svg>
          </button>
        </div>
        <div class="options">
          <label class="remember"><input type="checkbox" v-model="remember" :disabled="busy || !canRemember" @change="removeSavedAccount">记住账号</label>
          <button class="forgot" @click="explain('忘记密码', resetHint)" type="button">忘记密码？</button>
        </div>
        <button type="submit" class="submit" :disabled="busy">{{ busy ? '登录中…' : '登录' }}</button>
        <p id="cq-login-notice" role="alert">{{ notice }}</p>
      </form>
      <svg class="waves" aria-hidden="true"><use :href="'#cq-login-tide'"/></svg>
    </section>
    <svg class="waves land" aria-hidden="true"><use :href="'#cq-login-tide'"/></svg>
  </main>
  <dialog ref="dialog" aria-labelledby="cq-login-topic" aria-describedby="cq-login-detail">
    <h2 id="cq-login-topic">{{ topic }}</h2>
    <p id="cq-login-detail">{{ detail }}</p>
    <button class="submit" type="button" @click="dialog.close()" autofocus>知道了</button>
  </dialog>
</div>
</template>

<style scoped>
    * { box-sizing: border-box }
    .login-shell {
      color-scheme: dark;
      --ink: #f5fbff;
      --soft: #daedff;
      --hint: #c2d8f0;
      --accent: #57ecff;
      --glint: #41dfff;
      --logo-a: #f0ffff;
      --logo-b: #25e8ff;
      --logo-c: #299aff;
      --panel: linear-gradient(135deg, #468ee54a, #0838734d 20%, transparent 45%),
               linear-gradient(155deg,#0c428395,#04224fb0 70%,#073d7699);
      --edge: #72dfffad;
      --field: #b7dcff15;
      --border: #a2ccf673;
      --action: linear-gradient(105deg, #08c6de, #009cf5 62%, #067ff3);
      --shadow: inset 0 0 20px #42baff1c, 0 20px 75px #01163563;
      --button-shadow: inset 0 1px 5px #95feff8c,0 6px 22px #008dff45;
      --error: #ffcfb4;
      --panel-w: clamp(360px,29.2vw,500px);
      --unit: clamp(14px,1.08vw,18px);
    }
    .login-shell.day {
      color-scheme: light;
      --ink: #062e64;
      --soft: #214672;
      --hint: #5e7491;
      --accent: #005fbf;
      --glint: #279dff;
      --logo-a: #005fcf;
      --logo-b: #009df2;
      --logo-c: #0051be;
      --panel: linear-gradient(145deg,#ffffffbd,#edf7ffb8 54%,#deefffa6);
      --edge: #ffffffed;
      --field: #ffffffc7;
      --border: #b6cde6;
      --action: linear-gradient(110deg,#208eff,#025ce2);
      --shadow: inset 0 0 18px #fff9,0 18px 60px #18568335;
      --button-shadow: inset 0 1px 2px #b5edffb3,0 6px 18px #0665d93b;
      --error: #b3271b;
    }
    .login-shell {
      height:100dvh;overflow:auto;
      margin:0; background:#052858; color:var(--ink);
      font:var(--unit)/1.5 "Microsoft YaHei UI","Microsoft YaHei","PingFang SC","Noto Sans SC",sans-serif;
    }
    button,input {font:inherit;color:inherit}
    button {cursor:pointer;border:0;padding:0;background:none}
    button:focus-visible, input[type=checkbox]:focus-visible {outline:3px solid var(--accent);outline-offset:4px}
    svg {display:block;fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round}
    .symbol {width:1.36em;height:1.36em;flex:none}
    .page {
      height:100vh;height:100svh;min-height:max(610px,37em);
      position:relative;isolation:isolate;overflow:hidden;
    }
    .scene {
      position:absolute;inset:0 auto auto 0;
      width:max(100%,138svh);height:100%;z-index:-3;
    }
    .scene img {position:absolute;width:100%;height:100%;transition:opacity .55s}
    .sunny {opacity:0}
    .day .sunny {opacity:1}
    .scene[aria-hidden]::after {
      content:"";position:absolute;inset:0;
      background:linear-gradient(180deg,#001d4c66,transparent 46%,transparent 75%,#0019428c),
                 linear-gradient(90deg,transparent 54%,#0129655c 73%,#011e50b0);
    }
    .day .scene[aria-hidden]::after {
      background:linear-gradient(180deg,#e4f6ff60,transparent 47%,transparent 77%,#a5d7ff9e),
                 linear-gradient(90deg,transparent 55%,#baddff66 71%,#b7ddffac);
    }
    .brand {position:absolute;left:5.5%;top:10.2%;display:flex;align-items:center;gap:.52em;
      font-size:clamp(24px,2.63vw,62px);white-space:nowrap}
    .brand .mark {width:2.1em;height:1.65em;filter:drop-shadow(0 3px 10px #00bfff36)}
    .brand::before {content:"";order:1;width:1px;height:1.4em;background:currentColor;opacity:.52}
    .wordmark {order:2;text-align:center}
    h1 {margin:0;font-size:1.105em;line-height:1.25;letter-spacing:.045em;font-weight:700;text-shadow:0 .06em .2em #00143859}
    .day h1 {text-shadow:0 2px 8px #fff9}
    .tagline {display:flex;align-items:center;justify-content:center;margin:.86em 0 0;gap:1em;
      font-size:.41em;letter-spacing:.2em;color:var(--soft);font-weight:500}
    .tagline::before,.tagline::after,.welcome::before,.welcome::after {
      content:"";height:1px;width:3.4em;background:linear-gradient(90deg,transparent,var(--glint))}
    .tagline::after,.welcome::after {transform:rotate(180deg)}
    .tagline i {width:.24em;height:.24em;border-radius:50%;background:var(--accent)}
    .switch {position:absolute;top:4.6%;right:3.6%;display:flex;align-items:center;justify-content:center;
      gap:.55em;color:var(--soft);font-size:.9em;letter-spacing:.04em;padding:.58em 1.05em;
      background:#ffffff0a;border:1px solid #b7e3ff4d;border-radius:2em;transition:background .2s}
    .switch:hover {background:#ffffff26}
    .day .switch {border-color:#ffffffb3;background:#ffffff42}
    .day .switch:hover {background:#ffffff85}
    .switch svg {width:1.24em;height:1.24em}
    .day .sun,.moon {display:none}
    .day .moon {display:block}
    .pin {
      position:absolute;left:var(--x);top:var(--y);transform:translate(-50%,-100%);
      display:grid;justify-items:center;z-index:1;font-size:clamp(13px,1.02vw,19px);
      color:white;filter:drop-shadow(0 3px 9px #022a5199)
    }
    .pin::after {
      content:"";position:absolute;bottom:-.52em;width:2.8em;height:1em;
      border:1px solid #65faffc9;border-radius:50%;box-shadow:0 0 8px #21e6ff,inset 0 0 7px #47f1ff;
      animation:pulse 3.6s ease-out infinite;animation-delay:var(--delay,0s)
    }
    .pin:nth-child(2) {transform:translate(-50%,0);display:flex;flex-direction:column-reverse;align-items:center}
    .pin:nth-child(2)::after,.pin:nth-child(2) .leader::after {top:0;bottom:auto}
    .pin:nth-child(2) .leader::after {transform:translate(-50%,-50%)}
    .pin:nth-child(2)::after {top:-.5em}
    .callout {
      display:flex;align-items:center;gap:.55em;letter-spacing:.045em;
      background:linear-gradient(125deg,#037aaaac,#012856cc);
      color:white;border:1px solid #6eeeffad;border-radius:.45em;
      padding:.48em .9em;box-shadow:inset 0 0 10px #37b5ff50;
      backdrop-filter:blur(10px);transition:background .2s;
    }
    .day .callout {background:linear-gradient(125deg,#177bc3d9,#075295ca);border-color:#c7f7ff}
    .pin:hover .callout,.pin:focus-visible .callout {background:#006caa}
    .pin .symbol {color:#7ffaff}
    .leader {width:1px;height:var(--stem);background:linear-gradient(#b5faff,#5ef7ff);box-shadow:0 0 5px #2de6ff}
    .leader::after {content:"";position:absolute;left:50%;bottom:0;transform:translate(-50%,50%);
      width:.52em;height:.52em;border-radius:50%;background:white;box-shadow:0 0 5px 2px #00fcff,0 0 11px 5px #00cfff}
    @keyframes pulse {0%,15%{opacity:0;transform:scale(.4)}35%{opacity:1}100%{opacity:0;transform:scale(1.38)}}
    .panel {
      width:var(--panel-w);position:absolute;top:50%;right:6.6%;transform:translateY(-50%);
      border-radius:1.42em;overflow:hidden;background:var(--panel);border:1px solid var(--edge);
      backdrop-filter:blur(14px);box-shadow:var(--shadow);padding:2.45em 2.5em 4.65em;
    }
    .panel::after {content:"";position:absolute;top:0;right:6%;height:3px;width:11%;transform:skewX(45deg);
      background:var(--glint);box-shadow:0 0 16px 3px var(--glint)}
    .panel .mark {width:4.65em;height:3.6em;margin:auto;filter:drop-shadow(0 5px 14px #00cfff3b)}
    .welcome {display:flex;justify-content:center;align-items:center;gap:.58em;
      font-size:1.92em;letter-spacing:.12em;line-height:1.4;margin:.42em 0 1.05em}
    .welcome::before,.welcome::after {width:1.65em;opacity:.7}
    .field {display:flex;align-items:center;gap:.85em;border-radius:.55em;padding:0 1em;
      height:3.35em;background:var(--field);border:1px solid var(--border);color:var(--soft);
      transition:box-shadow .2s,border-color .2s}
    .field + .field {margin-top:1.32em}
    .field:focus-within {border-color:var(--glint);box-shadow:0 0 0 3px #39c8ff26}
    .field:has([aria-invalid=true]) {border-color:var(--error)}
    .field input {flex:1;min-width:0;width:100%;height:100%;border:0;outline:0;background:none;color:var(--ink);padding:0}
    .field input:focus-visible {outline:none}
    .field input::placeholder {color:var(--hint);opacity:1}
    .eye {display:grid;place-items:center;width:2.7em;height:100%;margin:0 -.8em 0 -.8em;color:var(--hint)}
    .eye:hover,.forgot:hover {color:var(--accent)}
    .eye[aria-pressed=true] .slash {display:none}
    .options {margin:1.3em 0 1.95em;display:flex;align-items:center;justify-content:space-between;font-size:.93em;color:var(--soft)}
    .remember {display:flex;align-items:center;gap:.5em;cursor:pointer}
    .remember input {margin:0;appearance:none;width:1.12em;height:1.12em;border:1px solid var(--border);
      background:var(--field);border-radius:.21em;cursor:pointer;display:grid;place-content:center}
    .remember input:checked {background:#0a83fa;border-color:#208ff8}
    .remember input:checked::before {content:"";width:.55em;height:.28em;border:solid white;border-width:0 0 2px 2px;transform:translateY(-.06em) rotate(-45deg)}
    .submit {display:block;font-weight:600;color:white;letter-spacing:.38em;text-indent:.38em;
      width:100%;background:var(--action);border-radius:.48em;box-shadow:var(--button-shadow);
      font-size:1.19em;height:2.84em;transition:filter .2s,transform .2s}
    .submit:disabled {cursor:wait;opacity:.8}
    .submit:hover {filter:brightness(1.08)}
    .submit:active {transform:translateY(1px)}
    #cq-login-notice {position:absolute;left:0;right:0;margin:.8em auto 0;text-align:center;color:var(--error);font-size:.9em}
    .waves {position:absolute;left:0;bottom:-1px;width:100%;height:10%;color:var(--glint);pointer-events:none;z-index:-1}
    .land {height:9%;opacity:.42}
    .day .land {color:#edfaff;opacity:.65}
    dialog {max-width:min(380px,88%);padding:1.85em;border:1px solid var(--edge);border-radius:1.1em;
      color:var(--ink);background:#082d5a;box-shadow:var(--shadow)}
    .day dialog {background:#f1f9ff}
    dialog::backdrop {background:#02172c80;backdrop-filter:blur(5px)}
    dialog h2 {margin:0;font-size:1.35em}
    dialog p {margin:1em 0 1.5em;line-height:1.9;color:var(--soft)}
    dialog .submit {font-size:1em;letter-spacing:.06em;text-indent:.06em}
    @media(min-aspect-ratio: 2/1) {
      .scene {height:112%;top:-5%}
      .brand {top:7.5%;font-size:min(2.55vw,6.4svh)}
      .panel {font-size:min(1em,2.45svh);width:min(var(--panel-w),68svh)}
    }
    @media(max-width:1250px) {
      .panel {right:4.5%}
      .brand {left:4%}
    }
    @media(max-width:1080px),(max-aspect-ratio: 4/3) {
      .brand {font-size:2.67vw;left:3.8%}
      .scene {width:112%;left:-5%}
      .panel {width:34%;padding:2em 2em 4em;right:3.7%}
      .tagline {font-size:.46em;gap:.72em;letter-spacing:.09em}
      .pin {font-size:12px}
    }
    @media(max-height:690px) and (min-width:861px) {
      .page {min-height:550px}
      .panel {font-size:14px;padding-top:1.6em;padding-bottom:3.7em}
      .switch {top:2.6%;font-size:12px}
    }
    @media(max-width:860px),(max-aspect-ratio: 10/11) {
      .page {height:auto;min-height:100svh;display:flex;flex-direction:column;justify-content:center;
        align-items:center;gap:clamp(142px,24svh,300px);padding:72px 16px 42px}
      .scene {width:100%;left:0}
      .scene img {height:max(365px,52%);object-fit:cover;object-position:30% center;mask-image:linear-gradient(black 76%,transparent)}
      .scene[aria-hidden] {background:#042457}
      .day .scene[aria-hidden] {background:#b6dcfc}
      .scene[aria-hidden]::after {background:linear-gradient(#00183a6b,transparent 50%,#00183763)}
      .day .scene[aria-hidden]::after {background:linear-gradient(#dfedff83,transparent 50%,#acd9fd5e)}
      .pin {display:none}
      .brand {position:relative;inset:-9px auto auto;font-size:min(4.82vw,29px);gap:.35em}
      h1 {font-size:1.035em;letter-spacing:.035em}
      .brand .mark {width:1.78em}
      .tagline {font-size:max(.45em,10px);letter-spacing:.04em}
      .tagline::before,.tagline::after {width:1.5em}
      .switch {top:18px;right:18px;font-size:12px}
      .panel {position:relative;inset:auto;width:min(92%,400px);transform:none;
        font-size:15px;padding:2.1em clamp(22px,7vw,38px) 4.35em}
      .welcome {font-size:1.7em}
      .panel .mark {width:4em;height:3.1em}
      .land {height:8%}
      .field input {font-size:16px}
    }
    @media(max-width:365px) {
      .panel {width:100%;font-size:14px}
      .tagline {gap:.52em}
      .tagline::before,.tagline::after {display:none}
      .brand {font-size:4.7vw}
    }
    @media(prefers-reduced-motion:reduce) {
      *,.pin::after {animation:none;transition:none}
    }
  </style>
