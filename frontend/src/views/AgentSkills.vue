<template>
  <section class="skills-page cc-surface">
    <header class="cc-page-header">
      <div class="cc-page-title-wrap">
        <span class="cc-page-icon" aria-hidden="true"><AppIcon name="Collection" :size="18" /></span>
        <div>
          <h2>Skills（技能管理）</h2>
          <p>从公开链接安装外部技能，或基于已授权运行提炼个人 SOP（标准作业流程）并提交规则审核</p>
        </div>
      </div>
      <div class="cc-page-actions">
        <button type="button" class="cc-btn" :disabled="loading || skillLoading" @click="refresh">
          <AppIcon name="Refresh" :size="14" />
          <span>{{ loading || skillLoading ? '刷新中…' : '刷新' }}</span>
        </button>
        <button type="button" class="cc-btn cc-btn-primary" :disabled="!sources.length || busy" @click="newDraft">
          <AppIcon name="Plus" :size="14" />
          <span>编写个人 SOP（标准流程）</span>
        </button>
      </div>
    </header>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <AgentLifecycleGuide label="个人 SOP（标准作业流程）与链接技能使用流程" :steps="skillStages" />

    <nav class="cc-underline-tabs" role="tablist" aria-label="技能分区">
      <button type="button" role="tab" :aria-selected="skillTab === 'installed'" :class="{ active: skillTab === 'installed' }" @click="skillTab = 'installed'">
        已登记技能 <span class="cc-tab-count">{{ skills.length }}</span>
      </button>
      <button type="button" role="tab" :aria-selected="skillTab === 'link'" :class="{ active: skillTab === 'link' }" @click="skillTab = 'link'">
        从链接安装 <span v-if="downloads.length" class="cc-tab-count">{{ downloads.length }}</span>
      </button>
      <button type="button" role="tab" :aria-selected="skillTab === 'sources'" :class="{ active: skillTab === 'sources' }" @click="skillTab = 'sources'">
        经验提炼来源 <span class="cc-tab-count">{{ sources.length }}</span>
      </button>
    </nav>

    <section v-show="skillTab === 'link'" class="source-panel link-install-panel">
      <h3><AgentSectionIcon kind="skills" small />从链接安装 Skill（技能包）</h3>
      <dl v-if="storageStatus" class="skill-storage-metrics"><div><dt>本人存储</dt><dd>{{ mib(storageStatus.usedBytes) }} / {{ mib(storageStatus.quotaBytes) }} MiB（兆字节）</dd></div><div><dt>已登记文件</dt><dd>{{ storageStatus.files ?? '—' }}</dd></div><div><dt>下载预留</dt><dd>{{ mib(storageStatus.reservedBytes) }} MiB（兆字节）</dd></div></dl>
      <p>支持公开 GitHub（代码托管平台）目录、skills.sh（技能目录）技能详情和魔搭 Skill（技能）链接；下载到本人后端存储后，再评测并提交独立审核。</p>
      <div class="skill-link-form"><label class="skill-link-source">来源链接<el-input v-model="linkUrl" aria-label="Skill（技能）来源链接" placeholder="https://github.com/组织/仓库/tree/main/skills/技能名" maxlength="1000" /></label><el-tag class="skill-link-role" effect="plain" round :type="linkRole ? 'primary' : 'info'">本人角色：{{ linkRole ? roleLabel(linkRole) : '正在核对' }}</el-tag><el-button type="primary" :disabled="busy || !linkUrl.trim() || !linksEnabled || !linkRole" :loading="linkBusy" @click="installLink"><AppIcon name="Download" :size="16" />确认下载为私人草稿</el-button></div>
      <p v-if="!linksEnabled && !linkError" class="detail-note">链接安装状态尚未核对，读取成功后才能下载。</p>
      <p>Git（版本库）来源固定提交，魔搭原生归档保存内容归档；脚本和附件只存档，不执行，也不自动启用。</p>
      <p v-if="linkError" class="error" role="alert">{{ linkError }}</p>
      <el-table :scrollbar-tabindex="0" role="region" aria-label="本人 Skill 下载记录" v-if="downloads.length" :data="pagedDownloads" row-key="download_id">
        <el-table-column label="来源" min-width="200"><template #default="{ row }"><span class="download-source">{{ row.source_url }}</span></template></el-table-column>
        <el-table-column label="下载状态" min-width="210"><template #default="{ row }"><StatusBadge domain="skillDownload" :code="row.status" :label="downloadLabel(row.status)" /><small v-if="row.error_code">{{ downloadError(row.error_code) }}</small></template></el-table-column>
        <el-table-column label="操作" width="120"><template #default="{ row }"><el-button v-if="row.skill_id" text @click="select({skillId:row.skill_id})">查看私人草稿</el-button><el-button v-if="['ERROR','NO_CHANGE','CLEANUP_ERROR'].includes(row.status)" text :disabled="busy" @click="cleanupDownload(row)">清理下载缓存</el-button><span v-else-if="row.status==='PURGED'">已清理文件</span></template></el-table-column>
      </el-table>
      <AppPagination v-if="downloadsTotal > 0" :current-page="downloadsPage" :page-size="downloadsPageSize" :total="downloadsTotal" :scroll-to-top="false" compact @current-change="setDownloadsPage" @size-change="setDownloadsPageSize" />
      <details v-if="storageCommands.length"><summary>本人存储清理记录</summary><p v-for="command in storageCommands" :key="command.request_id">{{ command.download_id }} · {{ command.status }} · 已核实清理 {{ command.removed_files }} 文件 {{ mib(command.removed_bytes) }} MiB</p></details>
    </section>

    <section v-show="skillTab === 'sources'" class="source-panel">
      <h3><AgentSectionIcon kind="skills" small />本人经验来源</h3>
      <p>授权已完成运行的工具记录后，即可基于该运行编写脱敏个人 SOP（标准作业流程）。</p>
      <div class="cc-source-row">
        <el-select v-model="sourceRunId" placeholder="选择本人已完成运行" aria-label="本人来源运行"><el-option v-for="run in runs" :key="run.runId" :value="run.runId" :label="skillTime(run.startedAt) + ' · ' + run.runId" /></el-select>
        <el-button :disabled="!sourceRunId || busy" @click="capture">授权提炼此运行</el-button>
        <el-button type="primary" :disabled="!sources.length || busy" @click="newDraft">编写个人 SOP（标准流程）</el-button>
      </div>
    </section>

    <div v-show="skillTab === 'installed'" class="cc-skills-list-wrap">
      <div v-if="supervisor" class="cc-skills-toolbar">
        <div class="cc-segmented" role="group" aria-label="技能列表范围">
          <button type="button" :class="{ active: skillGroup === 'all' }" :aria-pressed="skillGroup === 'all'" :disabled="busy" @click="switchSkillGroup('all')">全部可见技能</button>
          <button type="button" :class="{ active: skillGroup === 'review' }" :aria-pressed="skillGroup === 'review'" :disabled="busy" @click="switchSkillGroup('review')">待审核的链接技能</button>
        </div>
      </div>
      <el-table :scrollbar-tabindex="0" role="region" :aria-label="skillGroup==='review'?'待我审核的技能':'可查看的技能记录'" :data="pagedSkills" row-key="skillId" v-loading="skillLoading">
        <template #empty><CollectionEmptyState :loading="skillLoading" :error="skillError" :empty-title="skillCursor?'本批记录未能显示':skillGroup==='review'?'暂无待我审核的技能':'暂无可查看的技能'" :empty-description="skillCursor?'可读取下一批记录。':skillGroup==='review'?'这里显示其他账号提交的链接技能。':'可从链接下载私人草稿，或授权已有运行经验后编写。'" @retry="refreshSkills()" /></template>
        <el-table-column label="技能" min-width="240"><template #default="{row}"><div class="skill-list-name"><strong>{{ row.name||'技能名称未记录' }}</strong><small v-if="latestVisibleVersion(row)?.description" class="skill-list-desc">{{ latestVisibleVersion(row).description }}</small><small>最新可见版本 v{{ latestVisibleVersion(row)?.version??'未记录' }}</small></div></template></el-table-column>
        <el-table-column label="目标角色" width="100"><template #default="{ row }">{{ roleLabel(row.targetRole) }}</template></el-table-column>
        <el-table-column label="最新版本状态" min-width="145"><template #default="{ row }"><StatusBadge domain="skillVersion" :code="latestVisibleVersion(row)?.status" :label="stateLabel(latestVisibleVersion(row)?.status)" /></template></el-table-column>
        <el-table-column label="发布版本" width="100"><template #default="{ row }">{{ activeVisibleVersion(row)?.evidence?.sourceType === 'EXTERNAL_UPLOAD' ? '历史记录' : row.activeVersion ? 'v' + row.activeVersion : '未发布' }}</template></el-table-column>
        <el-table-column label="实际加载" width="100"><template #default="{row}">{{ knownCount(row.useCount)??'—' }}</template></el-table-column>
        <el-table-column label="维护" min-width="140"><template #default="{ row }"><StatusBadge domain="skillMaintenance" :code="skillMaintenance(row).code" /></template></el-table-column>
        <el-table-column label="操作" width="150"><template #default="{ row }"><el-button text :disabled="busy" @click="select(row)"><AppIcon name="Search" :size="15" />{{ skillGroup==='review'?'查看并审核':'查看与管理' }}</el-button></template></el-table-column>
      </el-table>
      <AppPagination v-if="skillsTotal > 0" :current-page="skillsPage" :page-size="skillsPageSize" :total="skillsTotal" :loading="skillLoading" @current-change="setSkillsPage" @size-change="setSkillsPageSize" />
      <p v-if="skillError && skills.length" class="error" role="alert">{{ skillError }}</p>
      <el-button v-if="skillCursor" class="skill-list-more" :loading="skillLoading" :disabled="busy" @click="refreshSkills(skillCursor)">加载更多{{ skillGroup==='review'?'待审记录':'技能' }}</el-button>
    </div>
    <el-dialog v-model="editing" class="learned-skill-dialog" append-to-body :title="editingSkill ? '修订技能版本' : '创建个人 SOP'" width="min(720px, 94vw)" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
      <el-form label-position="top" :disabled="busy" @submit.prevent="saveDraft">
        <el-form-item label="名称 小写字母数字和短横线"><el-input v-model="form.name" :disabled="!!editingSkill" maxlength="64" /></el-form-item>
        <el-form-item label="目标角色"><el-select v-model="form.targetRole" disabled><el-option label="员工" value="INSPECTOR" /><el-option v-if="supervisor" label="主管" value="SUPERVISOR" /></el-select></el-form-item>
        <el-form-item label="适用场景"><el-input v-model="form.description" maxlength="300" /></el-form-item>
        <el-form-item label="脱敏经验步骤 40 到 6000 字符"><el-input v-model="form.instructions" type="textarea" :rows="7" maxlength="6000" /></el-form-item>
        <el-form-item label="已授权来源"><el-select v-model="form.sourceRunId" @change="sourceChanged"><el-option v-for="source in sources" :key="source.run_id" :label="source.run_id" :value="source.run_id" /></el-select></el-form-item><el-form-item label="来源运行已成功的工具"><el-select v-model="form.tools" multiple><el-option v-for="tool in sourceTools" :key="tool" :value="tool" :label="tool" /></el-select></el-form-item>
      </el-form>
      <p v-if="dialogError" class="error" role="alert">{{ dialogError }}</p>
      <template #footer><el-button :disabled="busy" @click="editing=false"><AppIcon name="Close" :size="16" />取消</el-button><el-button type="primary" :loading="busy" @click="saveDraft">保存并校验</el-button></template>
    </el-dialog>
    <el-dialog v-model="detailOpen" class="learned-skill-dialog" append-to-body :title="linkedLatest ? '链接技能详情与审核' : '技能详情'" width="min(880px, 96vw)" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
      <template v-if="selected">
        <div class="skill-detail-heading"><span><AppIcon name="Collection" :size="24" /></span><div><h3>{{ selected.name }}</h3><p>{{ roleLabel(selected.targetRole) }} · 修订号 {{ selected.revision??'未记录' }} · 实际加载 {{ knownCount(selected.useCount)??'—' }}</p></div><StatusBadge domain="skillMaintenance" :code="skillMaintenance(selected).code" /></div>
        <p class="skill-published-context">当前发布 {{ activeVisibleVersion(selected)?.evidence?.sourceType === 'EXTERNAL_UPLOAD' ? '历史上传记录，已停止加载' : selected.activeVersion ? 'v' + selected.activeVersion : '无已发布版本' }}。{{ personalLatest ? '个人 SOP 通过规则校验后仅本人可用。' : '各版本的评测与发布记录可在下方查看。' }}</p>
        <el-alert v-if="latest?.evidence.sourceType === 'LINK'" title="当前仅审核与读取正文 脚本和附件不执行 不授予额外工具权限" type="info" :closable="false" />
        <el-alert v-if="externalLatest" title="外部上传功能已移除 此记录仅供历史查看或停用" type="info" :closable="false" />
        <SkillVersionRecord v-for="version in selected.versions" :key="version.version" :version="version" :active="version.version===selected.activeVersion&&version.evidence?.sourceType!=='EXTERNAL_UPLOAD'" :latest="version.version===latest?.version" />
        <el-button v-if="owned && latest?.evidence.sourceType === 'LINK' && selected.lifecycle !== 'ARCHIVED'" type="danger" :disabled="busy" @click="uninstallLink">卸载此链接技能</el-button>
        <section v-if="latest?.evidence.sourceType === 'LINK'" class="version-tools">
          <el-button v-if="owned && selected.targetRole === linkRole" :disabled="busy || !linksEnabled || latest.status === 'SUBMITTED'" @click="openUpgrade">下载原技能的新版本</el-button>
          <p v-else-if="owned && linkRole" class="detail-note">历史记录适用{{ roleLabel(selected.targetRole) }}。如需在当前角色使用，可从来源链接安装。</p>
          <template v-if="selected.versions.length > 1">
            <el-select v-model="compareFrom" aria-label="比较旧版本"><el-option v-for="v in selected.versions" :key="v.version" :label="'旧版本 v'+v.version" :value="v.version" /></el-select>
            <el-select v-model="compareTo" aria-label="比较新版本"><el-option v-for="v in selected.versions" :key="v.version" :label="'新版本 v'+v.version" :value="v.version" /></el-select>
            <el-button :disabled="busy || compareFrom === compareTo" @click="compareVersions">查看版本差异</el-button>
          </template>
        </section>
        <h4 class="skill-detail-section-title"><AppIcon name="DocumentChecked" :size="17" />规则评测</h4><p class="skill-detail-note">规则校验覆盖授权来源、适用工具和内容范围。</p><p v-if="!selected.evaluations.length">尚无已登记的规则评测</p>
        <article v-for="(evaluation, index) in selected.evaluations" :key="index" class="skill-rule-record"><header><strong>版本 {{ evaluation.version_no??'未记录' }}</strong><StatusBadge domain="skillRule" :code="skillRuleState(evaluation.result?.passed)" /></header><details><summary>查看逐项规则</summary><ul><li v-for="(passed, rule) in evaluation.result?.checks||{}" :key="rule"><span :title="rule">{{ skillRuleLabel(rule) }}</span><StatusBadge domain="skillRule" :code="skillRuleState(passed)" /></li></ul></details></article>
        <details class="skill-audit-history"><summary><AppIcon name="DocumentCopy" :size="16" />操作审计（{{ selected.audit.length }} 条已读取）</summary><AgentOperationHistory :records="selected.audit" kind="skill" label="当前 Skill 可见版本的操作记录" scope-note="记录当前可见版本的实际操作。" /></details>
        <div v-if="owned && latest && !externalLatest" class="actions">
          <el-button v-if="linkedLatest && ['DRAFT','EVALUATED'].includes(latest?.status)" :disabled="busy" @click="perform('eval')">运行规则 Eval（自动评测）</el-button>
          <el-button v-if="linkedLatest && latest?.status === 'EVALUATED'" type="primary" :disabled="busy" @click="perform('submit')">提交独立审核</el-button>
          <el-button v-if="personalLatest && ['DRAFT','EVALUATED','SUBMITTED'].includes(latest.status) && selected.activeVersion!==latest.version" :disabled="busy" @click="perform('eval')">校验并启用</el-button>
          <el-button v-if="personalLatest" :disabled="busy" @click="revise">修订新版本</el-button>
        </div>
        <section v-if="supervisor && !owned && linkedLatest && latest?.status === 'SUBMITTED'" class="review-panel">
          <el-checkbox v-model="businessReviewed" :disabled="busy">已核对经验的业务适用性</el-checkbox><el-checkbox v-model="privacyReviewed" :disabled="busy">已核对内容脱敏及角色权限</el-checkbox>
          <el-input v-model="reason" :disabled="busy" type="textarea" aria-label="审核意见" placeholder="审核意见" maxlength="500" />
          <el-button type="primary" :disabled="busy || !businessReviewed || !privacyReviewed || !reason.trim()" @click="decision('APPROVE')">审核并发布</el-button>
          <el-button :disabled="busy || !businessReviewed || !privacyReviewed || !reason.trim()" @click="decision('REJECT')">驳回</el-button>
        </section>
        <section v-if="(owned && personalLatest) || (supervisor && (externalLatest || selected.versions.some(v => v.status === 'APPROVED')))" class="review-panel">
          <el-input v-model="reason" :disabled="busy" aria-label="停用或版本回退原因" placeholder="停用或版本回退原因" maxlength="500" />
          <el-select v-if="!externalLatest" v-model="targetVersion" :disabled="busy" aria-label="选择可用版本" placeholder="选择可用版本"><el-option v-for="v in selected.versions.filter(v=>(v.status==='APPROVED' || (owned && personalLatest && v.status==='EVALUATED')) && v.evidence.sourceType !== 'EXTERNAL_UPLOAD')" :key="v.version" :value="v.version" :label="'v' + v.version" /></el-select>
          <el-button v-if="!externalLatest" :disabled="busy || !targetVersion || !reason.trim()" @click="rollback">切换到此版本</el-button><el-button type="danger" :disabled="busy || !reason.trim()" @click="archive">停用技能</el-button>
        </section>
      </template>
      <CollectionEmptyState v-if="!selected" :loading="detailLoading" :error="dialogError" empty-title="技能资料尚未读取" @retry="select({skillId:selectedSkillId})" />
      <p v-else-if="dialogError" class="error" role="alert">{{ dialogError }}</p>
    </el-dialog>
    <el-dialog v-model="upgradeOpen" class="learned-skill-dialog" append-to-body title="下载原技能的新版本" width="min(680px,94vw)" :close-on-click-modal="false" :close-on-press-escape="!upgradeBusy" :show-close="!upgradeBusy">
      <p>新包必须来自原仓库的同一技能目录 可以更换分支或固定提交 新版本仍需评测和独立审核 现有发布版本继续使用</p>
      <el-input v-model="upgradeUrl" :disabled="upgradeBusy" aria-label="技能升级来源链接" placeholder="原技能目录的分支或固定提交链接" maxlength="1000" />
      <p v-if="upgradeError" role="alert" class="error">{{ upgradeError }}</p>
      <template #footer><el-button :disabled="upgradeBusy" @click="upgradeOpen=false"><AppIcon name="Close" :size="16" />取消</el-button><el-button type="primary" :loading="upgradeBusy" :disabled="!upgradeUrl.trim()" @click="startUpgrade">确认下载新版本</el-button></template>
    </el-dialog>
    <el-dialog v-model="comparisonOpen" class="learned-skill-dialog" append-to-body title="技能版本差异" width="min(1000px,96vw)">
      <template v-if="comparison">
        <p>v{{ comparison.fromVersion }} → v{{ comparison.toVersion }} · 固定提交 {{ comparison.fromCommit }} → {{ comparison.toCommit }}</p>
        <p>新增文件 {{ comparison.addedFiles.length }} · 删除文件 {{ comparison.removedFiles.length }} · 修改文件 {{ comparison.changedFiles.length }}</p>
        <p v-for="path in comparison.addedFiles" :key="'a'+path">新增 {{ path }}</p><p v-for="path in comparison.removedFiles" :key="'r'+path">删除 {{ path }}</p><p v-for="path in comparison.changedFiles" :key="'c'+path">修改 {{ path }}</p>
        <p>适用场景 {{ comparison.descriptionChanged ? '已变化' : '未变化' }} · 正文 {{ comparison.contentChanged ? '已变化' : '未变化' }}</p>
        <template v-if="comparison.mode === 'LINE_DIFF'"><p>正文新增 {{ comparison.addedLines }} 行 · 删除 {{ comparison.removedLines }} 行</p><pre class="comparison-lines"><span v-for="(line,index) in comparison.lines" :key="index" :class="line.type==='ADD'?'line-added':'line-removed'">{{ line.type==='ADD'?'+':'−' }} {{ line.newLine||line.oldLine }} {{ line.text }}
</span></pre></template>
        <p v-if="comparison.truncated">变化预览有长度限制 请结合下方完整正文核对 逐行比较超出计算限额时仅提供并排正文</p>
        <div class="comparison-grid"><section><h4>旧正文 v{{ compareFrom }}</h4><pre class="skill-body-preview">{{ comparedBefore }}</pre></section><section><h4>新正文 v{{ compareTo }}</h4><pre class="skill-body-preview">{{ comparedAfter }}</pre></section></div>
      </template><p v-if="comparisonError" role="alert" class="error">{{ comparisonError }}</p>
    </el-dialog>
  </section>
</template>
<script setup>
import AgentSectionIcon from "@/components/chat/AgentSectionIcon.vue"
import AgentLifecycleGuide from '@/components/chat/AgentLifecycleGuide.vue'
import AgentOperationHistory from '@/components/chat/AgentOperationHistory.vue'
import CollectionEmptyState from '@/components/CollectionEmptyState.vue'
import AppPagination from '@/components/AppPagination.vue'
import SkillVersionRecord from '@/components/chat/SkillVersionRecord.vue'
import { useClientPagination } from '@/composables/useClientPagination'
import {skillTime,skillMaintenance,skillRuleState,skillRuleLabel,readSkillView,readSkillPage,skillPublishNotice} from '@/utils/skillPresentation'
import { knownCount } from '@/utils/countPresentation'
import { computed, ref, onMounted, onBeforeUnmount, watch } from 'vue'
import { captureAccountRequest } from '@/api/request'
import '@/assets/cc-switch-hub.css'
const request=captureAccountRequest()
const skillTab = ref('installed')
import { useRoute } from 'vue-router'
import { ElMessageBox } from 'element-plus'
const skills=ref([]), sources=ref([]), runs=ref([]), mine=ref(null), selected=ref(null), loading=ref(false), busy=ref(false), error=ref(''), dialogError=ref('')
const skillGroup=ref('all'),skillLoading=ref(false),skillError=ref(''),skillCursor=ref(null)
const detailLoading=ref(false),selectedSkillId=ref('')
let detailGeneration=0
const sourceRunId=ref(''), sourceTools=ref([]), editing=ref(false), detailOpen=ref(false), editingSkill=ref(null), reason=ref(''), targetVersion=ref(null), businessReviewed=ref(false), privacyReviewed=ref(false)
const form=ref({}), supervisor=computed(()=>mine.value?.role==='SUPERVISOR'), owned=computed(()=>selected.value?.ownerUserId===mine.value?.userId), latest=computed(()=>selected.value?.versions.find(v=>v.version===selected.value.latestVersion))
const externalLatest=computed(()=>latest.value?.evidence?.sourceType==='EXTERNAL_UPLOAD')
const latestVisibleVersion=row=>Array.isArray(row.versions)?row.versions.find(version=>version.version===row.latestVersion)||row.versions[0]:null
const activeVisibleVersion=row=>Array.isArray(row.versions)?row.versions.find(version=>version.version===row.activeVersion):null
const linkedLatest=computed(()=>latest.value?.evidence.sourceType==='LINK')
const personalLatest=computed(()=>latest.value?.evidence.sourceType==='RUN')
const skillStages=[{title:'选择经验来源',description:'授权本人已完成的运行'},{title:'生成个人 SOP',description:'自动校验来源、内容和工具权限'},{title:'本人使用',description:'在 Agent 中通过 /skill 调用'}]
const route=useRoute()
const storageStatus=ref(null), storageCommands=ref([])
const downloads=ref([]), linkUrl=ref(typeof route.query.installUrl==='string'?route.query.installUrl:''), linkBusy=ref(false), linkError=ref(''), linksEnabled=ref(false)
const { page: skillsPage, pageSize: skillsPageSize, total: skillsTotal, items: pagedSkills, setPage: setSkillsPage, setPageSize: setSkillsPageSize, resetPage: resetSkillsPage } = useClientPagination(skills)
const { page: downloadsPage, pageSize: downloadsPageSize, total: downloadsTotal, items: pagedDownloads, setPage: setDownloadsPage, setPageSize: setDownloadsPageSize } = useClientPagination(downloads)
const linkRole=computed(()=>['INSPECTOR','SUPERVISOR'].includes(mine.value?.role)?mine.value.role:'')
const headers={'X-Skill-Action':'update'}
const upgradeOpen=ref(false), upgradeUrl=ref(''), upgradeBusy=ref(false), upgradeError=ref(''), compareFrom=ref(null), compareTo=ref(null), comparisonOpen=ref(false), comparison=ref(null), comparisonError=ref('')
const comparedBefore=computed(()=>selected.value?.versions.find(v=>v.version===compareFrom.value)?.instructions||''), comparedAfter=computed(()=>selected.value?.versions.find(v=>v.version===compareTo.value)?.instructions||'')
let upgradeRequestId='', upgradeRevision=0, upgradeSkillId=''
let downloadTimer=null, downloadGeneration=0, stopped=false
let generation=0, skillGeneration=0, requestId=''
const roleLabel=role=>role==='SUPERVISOR'?'主管':'员工'
const stateLabel=status=>({DRAFT:'私人草稿',EVALUATED:'规则通过',SUBMITTED:'待主管审核',APPROVED:'已审核',REJECTED:'已驳回'}[status]||'无可见版本')
async function refresh(){await Promise.all([refreshContext(),refreshSkills()])}
async function refreshContext(){if(stopped)return;const n=++generation;loading.value=true;error.value='';try{const [identity,sourceList,history]=await Promise.all([request.get('/api/organization/me'),request.get('/api/agent/skills/sources'),request.get('/api/agent/runs',{params:{limit:50}})]);if(n!==generation)return;if(!Array.isArray(sourceList.data)||!Array.isArray(history.data))throw Error('技能来源未完整返回');mine.value=identity.data.data;sources.value=sourceList.data;runs.value=history.data.filter(run=>run.status==='COMPLETED')}catch(e){if(n===generation)error.value=e.response?.data?.message||'技能来源尚未启用或服务暂不可用'}finally{if(n===generation)loading.value=false}}
async function refreshSkills(before=null){
  if(stopped)return
  const n=++skillGeneration,group=skillGroup.value
  skillLoading.value=true;skillError.value=''
  try{
    const {data}=await request.get('/api/agent/skills/page',{params:{group,before}})
    if(n!==skillGeneration)return
    const page=readSkillPage(data,before)
    const merged=new Map((before?skills.value:[]).map(row=>[row.skillId,row]))
    for(const row of page.items)merged.set(row.skillId,row)
    skills.value=[...merged.values()];skillCursor.value=page.nextCursor
  }catch(e){if(n===skillGeneration)skillError.value=e.response?.data?.message||e.message||'技能列表暂不可用'}
  finally{if(n===skillGeneration)skillLoading.value=false}
}
function switchSkillGroup(group){
  if(group===skillGroup.value)return
  skillGroup.value=group;skills.value=[];skillCursor.value=null
  refreshSkills()
}
const downloadLabel=status=>({NEEDS_REVIEW:'退出待核对 保留配额',DOWNLOADING:'正在下载与核验',DRAFT_CREATED:'下载完成 已保存',ERROR:'下载失败 请核对来源',DOWNLOADED:'正在创建草稿',NO_CHANGE:'已核对 无版本变化',PURGING:'清理中 结果待核对',PURGED:'文件已清理',CLEANUP_ERROR:'清理未核实 请重试'}[status]||status)
const downloadError=code=>({SOURCE_TIMEOUT:'公开来源响应超时',SOURCE_CONNECTION_FAILED:'公开来源连接失败',DOWNLOAD_EXIT_UNVERIFIED:'尚不能确认下载进程退出 保留目录和配额 不自动重试',DOWNLOAD_NOT_STARTED:'排队任务未启动 已释放预留 可重新发起',SOURCE_AUTHENTICATION_REQUIRED:'来源要求认证 当前未配置',REMOTE_FILE_UNAVAILABLE:'公开来源暂不可访问',MARKET_SOURCE_NOT_VERIFIED:'市场页面的源码无法核验',PUBLIC_REPOSITORY_REQUIRED:'无法确认公开仓库',PUBLIC_SKILL_METADATA_REQUIRED:'公开技能资料不可核验',SKILL_DIRECTORY_AMBIGUOUS:'找到多个技能目录 请提供更明确的链接',SKILL_DIRECTORY_NOT_FOUND:'未找到对应技能目录',LICENSE_REQUIRED:'缺少许可证原文',PACKAGE_LICENSE_REQUIRED:'缺少技能目录适用的许可',SUPPORTED_LICENSE_REQUIRED:'许可无法核实或不在支持范围',LICENSE_DECLARATION_MISMATCH:'市场许可声明与包内许可不一致',PACKAGE_LIMIT_EXCEEDED:'下载包超过文件或大小限制',PACKAGE_STORAGE_LIMIT:'原始归档与技能文件超过存储上限',MARKET_SKILL_NAME_MISMATCH:'源码中的技能名称与市场不一致',REMOTE_BLOB_DIGEST_MISMATCH:'源码字节与固定提交摘要不一致',DOWNLOAD_LEASE_EXPIRED:'下载进程状态需核对',DOWNLOAD_OR_IMPORT_FAILED:'下载或导入未完成 请核对来源与权限'}[code]||'来源核验未通过：'+code)
async function refreshDownloads(){const n=++downloadGeneration;clearTimeout(downloadTimer);if(stopped)return;try{const [result,stats,audit]=await Promise.all([request.get('/api/agent/skills/links'),request.get('/api/agent/skills/links/storage'),request.get('/api/agent/skills/links/storage/audit')]);if(stopped||n!==downloadGeneration)return;downloads.value=result.data;storageStatus.value=stats.data;storageCommands.value=audit.data;linksEnabled.value=true;linkError.value='';if(downloads.value.some(d=>d.status==='DOWNLOADING')){clearTimeout(downloadTimer);downloadTimer=setTimeout(async()=>{await refreshDownloads();await refresh()},2500)}}catch(e){if(stopped||n!==downloadGeneration)return;downloads.value=[];storageStatus.value=null;storageCommands.value=[];linksEnabled.value=false;linkError.value=e.response?.data?.message||'链接安装未启用或服务暂不可用'}}
const mib=value=>knownCount(value)===null?'—':(knownCount(value)/1048576).toFixed(2)
async function cleanupDownload(row){try{await ElMessageBox.confirm('清理本人未被任何技能版本引用的下载缓存 实际删除本地包文件 保留来源记录和清理审计 已审核及历史版本引用的包会拒绝清理','确认清理下载缓存',{confirmButtonText:'确认清理',cancelButtonText:'取消'});busy.value=true;const result=(await request.post('/api/agent/skills/links/downloads/'+row.download_id+'/cleanup',{requestId:crypto.randomUUID(),confirmed:true},{headers})).data;if(result.status!=='COMPLETED')throw new Error('清理结果尚未全部核实 请刷新存储和清理记录');await refreshDownloads()}catch(e){if(e!=='cancel'&&e!=='close')linkError.value=e.response?.data?.message||e.message||'清理结果未核实'}finally{busy.value=false}}
async function installLink(){
  const url=linkUrl.value.trim(), targetRole=linkRole.value
  if(!url || !targetRole || !linksEnabled.value || linkBusy.value || busy.value)return
  linkBusy.value=true;linkError.value=''
  try{
    await ElMessageBox.confirm('将从此公开链接下载固定版本到本人后端存储 不运行脚本 不自动启用 下载完成后需规则 Eval 和另一名主管审核','确认链接下载',{confirmButtonText:'确认下载',cancelButtonText:'取消'})
    await request.post('/api/agent/skills/links',{url,targetRole,requestId:crypto.randomUUID(),confirmed:true},{headers})
    await refreshDownloads()
  }catch(e){if(e!=='cancel'&&e!=='close')linkError.value=e.response?.data?.message||'下载结果尚未核实 请刷新核对'}finally{linkBusy.value=false}
}
function openUpgrade(){upgradeSkillId=selected.value.skillId;upgradeRevision=selected.value.revision;upgradeUrl.value=latest.value.evidence.sourceUrl;upgradeRequestId=crypto.randomUUID();upgradeError.value='';upgradeOpen.value=true}
async function startUpgrade(){upgradeBusy.value=true;upgradeError.value='';try{await request.post('/api/agent/skills/links/'+upgradeSkillId+'/upgrade',{url:upgradeUrl.value.trim(),expectedRevision:upgradeRevision,requestId:upgradeRequestId,confirmed:true},{headers});upgradeOpen.value=false;await refreshDownloads()}catch(e){upgradeError.value=e.response?.data?.message||'升级下载结果尚未核实 请刷新核对 若更换参数需重新打开升级窗口'}finally{upgradeBusy.value=false}}
async function compareVersions(){comparisonOpen.value=true;comparison.value=null;comparisonError.value='';try{comparison.value=(await request.get('/api/agent/skills/links/'+selected.value.skillId+'/compare',{params:{fromVersion:compareFrom.value,toVersion:compareTo.value}})).data}catch(e){comparisonError.value=e.response?.data?.message||'版本差异暂不可读取 请刷新核对权限和文件完整性'}}
async function uninstallLink(){try{await ElMessageBox.confirm('停止加载本人安装的此技能 保留下载包、许可证、版本及审核审计 之后恢复需再次明确审核版本切换','确认卸载链接技能',{confirmButtonText:'确认卸载',cancelButtonText:'取消'});busy.value=true;selected.value=(await request.post('/api/agent/skills/links/'+selected.value.skillId+'/uninstall',{expectedRevision:selected.value.revision,reason:'用户明确卸载本人链接技能'},{headers})).data;await refresh()}catch(e){if(e!=='cancel'&&e!=='close')dialogError.value=e.response?.data?.message||'卸载结果尚未核实 请刷新核对'}finally{busy.value=false}}
async function capture(){try{await ElMessageBox.confirm('同意从此运行保存成功工具名和完成时间供经验提炼 不保存聊天正文和业务参数','授权经验来源',{confirmButtonText:'明确授权',cancelButtonText:'取消'});busy.value=true;await request.post('/api/agent/skills/sources/'+encodeURIComponent(sourceRunId.value)+'/consent',null,{headers});await refresh()}catch(e){if(e!=='cancel'&&e!=='close')error.value=e.response?.data?.message||'来源授权失败'}finally{busy.value=false}}
function sourceChanged(){form.value.tools=[];sourceTools.value=sources.value.find(source=>source.run_id===form.value.sourceRunId)?.tools||[]}
function newDraft(){editingSkill.value=null;form.value={name:'',targetRole:linkRole.value,description:'',instructions:'',sourceRunId:sources.value[0]?.run_id||'',tools:[]};requestId=crypto.randomUUID();dialogError.value='';editing.value=true;sourceChanged()}
async function select(row){if(busy.value||stopped||!row?.skillId)return;const n=++detailGeneration,id=row.skillId;selectedSkillId.value=id;detailLoading.value=true;reason.value='';targetVersion.value=null;businessReviewed.value=false;privacyReviewed.value=false;dialogError.value='';detailOpen.value=true;selected.value=null;try{const value=readSkillView((await request.get('/api/agent/skills/'+id)).data);if(n!==detailGeneration||stopped||!detailOpen.value)return;if(value.skillId!==id)throw Error('技能编号不一致');selected.value=value;compareTo.value=selected.value.versions[0]?.version;compareFrom.value=selected.value.versions[1]?.version||compareTo.value;comparison.value=null}catch(e){if(n===detailGeneration&&!stopped)dialogError.value=e.response?.data?.message||e.message||'技能详情不可用'}finally{if(n===detailGeneration)detailLoading.value=false}}
async function revise(){editingSkill.value=selected.value;const v=latest.value;form.value={name:selected.value.name,targetRole:selected.value.targetRole,description:v.description,instructions:v.instructions,sourceRunId:v.sourceRunId,tools:[...v.tools]};requestId=crypto.randomUUID();dialogError.value='';editing.value=true;sourceTools.value=v.evidence.tools||[]}
async function saveDraft(){if(busy.value||stopped)return;busy.value=true;dialogError.value='';try{const url=editingSkill.value?'/api/agent/skills/'+editingSkill.value.skillId+'/versions?expectedRevision='+editingSkill.value.revision:'/api/agent/skills';const r=await request.post(url,{...form.value,requestId},{headers});if(stopped)return;selected.value=readSkillView(r.data);editing.value=false;detailOpen.value=true;await refresh()}catch(e){if(!stopped)dialogError.value=e.response?.data?.message||'保存结果尚未核实 请刷新后核对'}finally{busy.value=false}}
async function perform(action,extra={}){busy.value=true;dialogError.value='';try{selected.value=(await request.post('/api/agent/skills/'+selected.value.skillId+'/'+action,{expectedRevision:selected.value.revision,...extra},{headers})).data;await refresh()}catch(e){dialogError.value=e.response?.data?.message||'操作结果尚未核实 请刷新后核对'}finally{busy.value=false}}
async function decision(value){try{await ElMessageBox.confirm(value==='APPROVE'?skillPublishNotice(latest.value?.evidence.sourceType,selected.value.targetRole):'确认驳回此技能版本','确认审核决定',{confirmButtonText:value==='APPROVE'?'确认发布':'确认驳回',cancelButtonText:'取消'});await perform('decision',{decision:value,reason:reason.value,businessReviewed:businessReviewed.value,privacyReviewed:privacyReviewed.value})}catch{}}
async function rollback(){try{await ElMessageBox.confirm('确认切换到 v'+targetVersion.value+' 后续技能读取将使用该版本','确认版本切换',{confirmButtonText:'确认切换',cancelButtonText:'取消'});await perform('rollback',{targetVersion:targetVersion.value,reason:reason.value})}catch{}}
async function archive(){try{await ElMessageBox.confirm('停用后助手不能继续加载此技能 保留全部版本与审计','确认停用',{confirmButtonText:'确认停用',cancelButtonText:'取消'});await perform('archive',{reason:reason.value})}catch{}}
watch(detailOpen,open=>{if(!open){detailGeneration++;detailLoading.value=false}})
onMounted(async()=>{await refresh();await refreshDownloads()});onBeforeUnmount(()=>{stopped=true;generation++;skillGeneration++;downloadGeneration++;detailGeneration++;clearTimeout(downloadTimer)})
</script>
<style scoped>
.cc-skills-toolbar{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;margin-bottom:14px}
.skill-list-desc{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;color:#52525b!important;font-size:12.5px!important;line-height:1.5}
.cc-source-row{display:flex;align-items:center;flex-wrap:wrap;gap:10px;margin-top:12px}
.skill-list-controls{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:12px}.skill-list-controls .el-button+.el-button{margin-left:0}.skill-list-more{margin-top:12px}
.download-source{overflow-wrap:anywhere}.skill-link-role{flex:none;align-self:flex-end;height:36px;margin-right:4px;padding:0 14px;font-size:13.5px;font-weight:550}.link-install-panel>.el-input{margin-bottom:12px}.skills-page{padding:0}.skills-page p{color:#71717a;font-size:13px;line-height:1.7}.source-panel,.version-card,.review-panel,.eval-row{margin:0 0 16px;padding:18px 20px;background:#ffffff;border:1px solid #e5e7eb;border-radius:12px}.source-panel .el-select{width:min(480px,100%)}.version-card pre{white-space:pre-wrap;overflow-wrap:anywhere;font:inherit;line-height:1.8;color:#18181b}.actions,.review-panel{display:flex;gap:12px;flex-wrap:wrap}.review-panel .el-textarea,.review-panel .el-input{width:100%}.error{color:#b42318!important}.audit-row{overflow-wrap:anywhere}.skills-page :deep(.el-dialog__body){max-height:70vh;overflow:auto}@media(max-width:600px){.source-panel .el-button{margin:0}}
</style>
<style>
.learned-skill-dialog .el-dialog__body{max-height:65vh;overflow:auto;overscroll-behavior:contain}.learned-skill-dialog .version-card,.learned-skill-dialog .review-panel,.learned-skill-dialog .eval-row{margin:18px 0;padding:16px;background:#f7faff;border:1px solid #dce7f7;border-radius:12px}.learned-skill-dialog pre{white-space:pre-wrap;overflow-wrap:anywhere;font:inherit;line-height:1.8}.learned-skill-dialog p{line-height:1.7;font-size:13px;overflow-wrap:anywhere}.learned-skill-dialog .actions,.learned-skill-dialog .review-panel{display:flex;gap:12px;flex-wrap:wrap}.learned-skill-dialog .review-panel .el-textarea,.learned-skill-dialog .review-panel .el-input{width:100%}.learned-skill-dialog .error{color:#b42318}.learned-skill-dialog button{transition:transform .15s ease}.learned-skill-dialog button:hover:not(:disabled){transform:scale(1.02)}.learned-skill-dialog button:active:not(:disabled){transform:scale(.98)}@media(prefers-reduced-motion:reduce){.learned-skill-dialog button{transition:none;transform:none!important}}@media(max-width:600px){.learned-skill-dialog .el-dialog__body{padding:12px}.learned-skill-dialog .version-card{padding:12px}}
</style>

<style>
.learned-skill-dialog .skill-body-preview{max-height:280px;overflow:auto;overscroll-behavior:contain;padding:10px;border:1px solid #dce7f7;border-radius:8px;background:#fff}
</style>

<style>
.learned-skill-dialog .version-tools{display:flex;gap:12px;flex-wrap:wrap;margin:16px 0}.learned-skill-dialog .version-tools .el-select{width:160px}.learned-skill-dialog .comparison-grid{display:grid;grid-template-columns:1fr 1fr;gap:14px}.learned-skill-dialog .comparison-grid>section{min-width:0}.learned-skill-dialog .comparison-lines{max-height:260px;overflow:auto}.learned-skill-dialog .line-added{color:#175cd3}.learned-skill-dialog .line-removed{color:#b42318}@media(max-width:600px){.learned-skill-dialog .comparison-grid{grid-template-columns:1fr}}
</style>
