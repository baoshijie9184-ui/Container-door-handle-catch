<template>
  <div class="login-page">
    <BeijingClock class="login-clock" />
    <section class="login-showcase" aria-label="系统介绍">
      <a class="login-brand" href="#/login" :title="SYSTEM_NAME" :aria-label="SYSTEM_NAME">
        <img src="/favicon.svg" width="40" height="40" alt="" />
        <span>{{ SYSTEM_SHORT_NAME }}<small>{{ SYSTEM_TAGLINE }}</small></span>
      </a>
      <div class="showcase-inner">
        <h1>集装箱门把手盖<br /><em>视觉检测</em></h1>
      </div>
    </section>
    <section class="login-panel" aria-labelledby="login-title">
      <div class="login-card">
        <span class="login-card-icon"><AppIcon name="Key" :size="24" /></span>
        <h2 id="login-title">登录工作空间</h2>
        <el-alert v-if="loginError" id="login-error" ref="loginErrorRef" tabindex="-1" :title="loginError" type="error" :closable="false" show-icon role="alert" />
        <p v-if="!online" class="login-inline-note is-warning" role="status"><AppIcon name="Connection" :size="15" />浏览器报告网络已断开，请核对连接。恢复后不会自动提交登录。</p>
        <el-form ref="loginFormRef" :model="loginForm" :rules="rules" :disabled="loading || loginAccepted" label-position="top" class="login-form" :aria-busy="loading" @submit.prevent="handleLogin">
          <el-form-item label="工号" prop="username">
            <el-input v-model="loginForm.username" name="username" placeholder="请输入工号（如 SUP-001 / DET-001）" size="large" :prefix-icon="UserIcon" autocomplete="username" autocapitalize="none" :spellcheck="false" :disabled="loading" :aria-describedby="loginError ? 'login-error' : undefined" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="loginForm.password" name="password" type="password" placeholder="请输入密码" size="large" show-password :prefix-icon="LockIcon" autocomplete="current-password" :disabled="loading" :aria-describedby="[loginError ? 'login-error' : '', capsLock ? 'login-caps-lock' : ''].filter(Boolean).join(' ') || undefined" @keydown="updateCapsLock" @keyup="updateCapsLock" @blur="capsLock = false" />
          </el-form-item>
          <p v-if="capsLock" id="login-caps-lock" class="login-inline-note is-warning" role="status"><AppIcon name="Warning" :size="15" />大写锁定已开启，请注意密码大小写</p>
          <div class="login-options"><el-checkbox v-model="rememberMe" :disabled="loading">记住工号</el-checkbox><el-button link type="primary" :disabled="loading" @click="showForgotDialog = true">忘记密码</el-button></div>
          <p v-if="!preferenceAvailable || !userStore.displayCacheAvailable" class="login-inline-note" role="status"><AppIcon name="Document" :size="14" />浏览器暂不能保存账号偏好，本次登录仍可继续</p>
          <el-button v-if="!loginAccepted" type="primary" :loading="loading" class="login-button" size="large" native-type="submit"><span>{{ loading ? '正在登录' : '登录系统' }}</span><AppIcon v-if="!loading" name="ArrowRight" :size="17" /></el-button>
          <a v-else class="login-open-workspace" :href="router.resolve(loginDestination).href" @click.prevent="reloadRoute(router, loginDestination)">{{ loading ? '正在打开工作空间' : '重新打开工作空间' }}<AppIcon name="ArrowRight" :size="17" /></a>
        </el-form>
      </div>

    </section>
    <el-dialog v-model="showForgotDialog" title="找回密码" width="min(440px, 94vw)" class="login-password-help">
      <div class="password-help-heading"><AppIcon name="Key" :size="21" /><strong>联系企业主管或系统管理员</strong></div>
      <p class="password-help">请提供需要核对的工号，由有权限的管理员处理账号与密码问题。当前页面不支持自行重置。</p>
      <template #footer><el-button type="primary" @click="showForgotDialog = false">知道了</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import BeijingClock from '@/components/BeijingClock.vue'
import {SYSTEM_NAME, SYSTEM_SHORT_NAME, SYSTEM_TAGLINE} from '@/utils/systemBrand'
import { ref, reactive, nextTick, onMounted, onUnmounted } from 'vue'
import { User as UserIcon, Lock as LockIcon } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { readAccountPreference, writeAccountPreference } from '@/utils/accountPreferences'
import { isRouteAssetError, reloadRoute } from '@/utils/navigationFeedback'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const loading = ref(false)
const loginError = ref('')
const loginAccepted = ref(false)
const loginDestination = ref('/home')
const loginFormRef = ref(null)
const loginErrorRef = ref(null)
const online = ref(typeof navigator === 'undefined' || navigator.onLine !== false)
const capsLock = ref(false)
const preferenceAvailable = ref(true)
const rememberMe = ref(false)
const showForgotDialog = ref(false)
let pageActive = true

function updateNetwork() { online.value = navigator.onLine !== false }
function updateCapsLock(event) { capsLock.value = event.getModifierState?.('CapsLock') === true }
function resolveLoginDestination(candidate) {
  if (typeof candidate !== 'string' || !candidate.startsWith('/') || candidate.startsWith('//') || candidate.includes('\\')) return '/home'
  const destination = router.resolve(candidate)
  return destination.name && destination.name !== 'notFound' && destination.meta.requiresAuth ? destination.fullPath : '/home'
}

const loginForm = reactive({
  username: '',
  password: ''
})

onMounted(() => {
  window.addEventListener('online', updateNetwork)
  window.addEventListener('offline', updateNetwork)
  const saved = readAccountPreference('rememberedUser')
  preferenceAvailable.value = saved.available
  if (saved.value) {
    loginForm.username = saved.value
    rememberMe.value = true
  }
})
onUnmounted(() => {
  pageActive = false
  window.removeEventListener('online', updateNetwork)
  window.removeEventListener('offline', updateNetwork)
  loginForm.password = ''
})

const rules = {
  username: [
    { required: true, message: '请输入工号', trigger: ['blur', 'change'] }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: ['blur', 'change'] }
  ]
}

const handleLogin = async () => {
  if (!loginFormRef.value || loading.value || loginAccepted.value) return
  loginError.value = ''
  loading.value = true

  try {
    await loginFormRef.value.validate()
  } catch {
    loading.value = false
    await nextTick()
    if (pageActive) loginFormRef.value?.$el?.querySelector('.el-form-item.is-error input')?.focus()
    return
  }
  if (!pageActive) return

  try {
    loginDestination.value = resolveLoginDestination(route.query.redirect)
    await userStore.login({ username: loginForm.username, password: loginForm.password })
    if (!pageActive) return
    loginAccepted.value = true
    loginForm.password = ''
    preferenceAvailable.value = writeAccountPreference('rememberedUser', rememberMe.value ? loginForm.username : null)
    if (preferenceAvailable.value && userStore.displayCacheAvailable) ElMessage.success('登录成功，欢迎回来')
    else ElMessage.warning('已登录，浏览器暂不能保存账号偏好，下次可能需要重新填写用户名')
    await router.push(loginDestination.value)
  } catch (error) {
    if (!pageActive) return
    // Only this successful form submission gets one automatic recovery. A fresh
    // document restores the cookie session and never enters this handler again.
    if (loginAccepted.value && online.value && isRouteAssetError(error)) {
      reloadRoute(router, loginDestination.value)
      return
    }
    loginError.value = loginAccepted.value ? '已登录，请重新打开工作空间。' : error.message || '登录失败，请检查账号信息或稍后重试'
    await nextTick()
    loginErrorRef.value?.$el?.focus()
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-clock { grid-column:1/-1; justify-self:end; align-items:center; }
.login-page {
  grid-template-rows:auto 1fr;
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(380px, 1fr);
  row-gap:6px;
  min-height: 100vh;
  min-height: 100dvh;
  padding: clamp(12px, 1.45vw, 24px);
  background: radial-gradient(1200px 600px at 85% 10%, #e7eeff 0, transparent 60%), var(--app-bg);
}
.login-showcase { position:relative; isolation:isolate; overflow:hidden; display:flex; flex-direction:column; justify-content:space-between; gap:24px; min-width:0; padding:clamp(28px,3.4vw,60px); border-radius:22px; background:var(--app-ink); box-shadow:0 30px 60px -30px #0d162699, 0 10px 20px -12px #0d162666; }
.login-showcase::before { content:''; position:absolute; inset:0; z-index:-2; background:url('../assets/images/container-lock.webp') center 48% / cover; filter:grayscale(1) contrast(1.08); }
.login-showcase::after { content:''; position:absolute; inset:0; z-index:-1; background:linear-gradient(180deg, #0d1626b3 0, #0d162640 38%, #0d1626e6 100%), linear-gradient(90deg, #0d162680 0, transparent 70%); }
.login-brand { display:inline-flex; align-items:center; align-self:flex-start; gap:12px; color:#f4f7fc; font-size:17px; font-weight:650; }
.login-brand img { border-radius:10px; }
.login-brand small { display:block; margin-top:2px; font-size:11px; font-weight:450; letter-spacing:.08em; color:#b9c4d6; }
.showcase-inner { order:2; }
.showcase-inner h1 { margin:0; font-size:clamp(38px,4.2vw,72px); line-height:1.12; font-weight:720; letter-spacing:-.04em; color:#fff; text-wrap:balance; }
.showcase-inner em { color:var(--app-ink-accent); font-style:normal; }
.showcase-inner p { margin-top:16px; font-size:14px; line-height:1.85; color:var(--app-text-secondary); }
.login-panel { display: flex; flex-direction: column; justify-content: center; align-items: center; position: relative; min-width: 0; padding: 70px 32px; }
.login-card { width: 100%; max-width: 440px; padding: 40px 40px 36px; box-sizing: border-box; border: 1px solid #e4e9f0; border-radius: 20px; background: #fff; box-shadow: 0 2px 4px -1px #0f172a0d, 0 24px 56px -20px #0f172a33; animation: login-reveal 320ms cubic-bezier(.16,1,.3,1) both; }
.login-card-icon { display: grid; place-items: center; width: 52px; height: 52px; margin-bottom: 18px; color: #fff; border-radius: 15px; background: linear-gradient(145deg, #2f6df0 0, #1a3f97 100%); box-shadow: inset 0 1px 0 #ffffff40, 0 10px 20px -10px #1d4ed8b3; }
.login-card h2 { margin-bottom: 24px; font-size: clamp(28px, 2.4vw, 36px); line-height: 1.3; font-weight: 720; letter-spacing: -.03em; }
.login-card-desc { margin: 9px 0 30px; font-size: 14px; color: var(--app-text-secondary); }
.login-card .el-alert { margin-bottom: 20px; }
.login-form :deep(.el-form-item__label) { font-weight: 550; color: var(--app-text); }
.login-form :deep(.el-input__wrapper) { min-height: 48px; padding-inline: 15px; border-radius: 9px; border: 1px solid var(--app-border-strong); background: white; }
.login-form :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 1px var(--app-primary) inset, 0 0 0 3px var(--app-primary-glow); }
.login-form :deep(.el-form-item) { margin-bottom: 23px; }
.login-options { display:flex; align-items:center; justify-content:space-between; margin:0 0 20px; gap:12px; }
.login-remember-note { margin:0 0 18px; color:var(--app-text-secondary); font-size:12px; line-height:1.8; }
.login-inline-note { display:flex; align-items:flex-start; gap:7px; margin:0 0 15px; padding:9px 10px; border-radius:7px; color:var(--app-text-secondary); background:var(--app-info-soft); font-size:12px; line-height:1.8; overflow-wrap:anywhere; }
.login-inline-note > .el-icon { flex:0 0 auto; margin-top:3px; }
.login-inline-note.is-warning { color:var(--app-warning); background:var(--app-warning-soft); }
.login-open-workspace { display:flex; align-items:center; justify-content:space-between; gap:12px; width:100%; min-height:46px; box-sizing:border-box; padding:11px 18px; border-radius:8px; color:white; background:var(--app-primary); font-size:14px; text-decoration:none; }
.login-open-workspace:hover { background:var(--app-primary-hover); }
.login-form :deep(.el-form-item.is-error .el-input__wrapper) { border-color:var(--app-danger); }
.login-card .el-alert:focus-visible { outline:2px solid var(--app-danger); outline-offset:3px; }
.password-help-heading { display:flex; align-items:center; gap:9px; margin:4px 0 12px; color:var(--app-text); font-size:14px; line-height:1.7; }
.password-help-heading > .el-icon { flex:0 0 auto; color:var(--app-primary); }
.login-page :is(button,a,input):focus-visible { outline:2px solid var(--app-primary); outline-offset:3px; }
.login-button { width: 100%; height: 48px; border-radius: 9px; font-weight: 600; }
.login-button :deep(> span) { width: 100%; justify-content: space-between; }
.login-card-footer { display: flex; align-items: center; gap: 7px; color: var(--app-text-muted); font-size: 12px; line-height: 1.8; }
.login-card-footer { margin-top: 22px; justify-content: center; }
.login-card-footer > .el-icon { flex-shrink:0; }
.password-help { color: var(--app-text-secondary); line-height: 1.8; }
@keyframes login-reveal { from { opacity: 0; transform: translateY(5px); } to { opacity: 1; transform: none; } }
@media (max-width: 800px) {
  .login-page { grid-template-columns: minmax(0, 1fr); grid-template-rows: auto auto 1fr; padding: 10px; }
  .login-showcase { padding:16px 20px; border-radius:14px; }
  .login-card { padding: 28px 22px; }
  .showcase-inner { display: none; }
  .login-panel { padding: 30px 16px 20px; }
  .login-card-desc { margin-bottom: 22px; }
}
@media (max-height: 630px) and (min-width: 801px) {
  .login-panel { padding-block: 26px; }
}
@media(prefers-reduced-motion: reduce) { .login-card { animation: none; } }
</style>
