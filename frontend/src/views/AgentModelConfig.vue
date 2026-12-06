<template>
  <section class="model-config-page cc-surface" aria-labelledby="model-config-title">
    <el-alert v-if="error && available" :title="error" type="error" :closable="false" role="alert" class="cc-top-alert" />
    <el-alert v-if="modelChanged" title="模型配置已有新记录，当前编辑内容已保留" type="warning" :closable="false" class="cc-top-alert">
      <el-button text @click="refreshModelLatest">核对最新状态</el-button>
    </el-alert>
    <div v-if="notice" role="status" class="cc-banner success cc-top-alert">
      <span>{{ notice }}</span>
      <button type="button" class="cc-icon-btn" aria-label="关闭提示" @click="notice = ''"><AppIcon name="Close" :size="14" /></button>
    </div>

    <div v-if="available && active" class="cc-hub-shell">
      <!-- Left CC Switch Rail: API-Key Providers + Config Sections -->
      <aside class="cc-hub-sidebar" aria-label="供应商与配置导航">
        <div class="cc-hub-brand">
          <div class="cc-hub-brand-title">
            <span class="cc-hub-brand-mark" aria-hidden="true">密钥</span>
            <span>模型供应商</span>
          </div>
          <span class="cc-tag">V{{ activeRevision }}</span>
        </div>

        <div class="cc-hub-section-label">API Key（接口密钥）供应商</div>
        <nav class="cc-hub-nav" aria-label="供应商列表">
          <button
            type="button"
            class="cc-hub-nav-item"
            :class="{ active: activeView === 'provider:all' }"
            @click="activeView = 'provider:all'"
          >
            <AppIcon name="Cpu" :size="16" />
            <span>全部供应商</span>
            <span class="cc-hub-nav-meta">{{ activeModelList.filter(m => m.enabled).length }}/{{ activeModelList.length }}</span>
          </button>

          <button
            v-for="item in providerSummaries"
            :key="item.key"
            type="button"
            class="cc-hub-nav-item"
            :class="{ active: activeView === 'provider:' + item.key }"
            @click="selectProviderTab(item.key)"
          >
            <span
              class="cc-provider-badge"
              :style="{ color: item.color, background: item.bg, borderColor: item.border }"
              aria-hidden="true"
            >{{ item.code }}</span>
            <span class="cc-nav-ellipsis">{{ item.shortLabel }}</span>
            <span class="cc-hub-nav-meta">
              <i
                class="cc-status-dot"
                :class="item.openCircuits ? 'warn' : item.configured ? 'ok' : ''"
                :title="item.openCircuits ? '存在熔断等待中的模型' : item.configured ? 'API Key 已配置' : 'API Key 未配置'"
              />
              {{ item.enabled }}
            </span>
          </button>
        </nav>

        <div class="cc-hub-divider" aria-hidden="true" />
        <div class="cc-hub-section-label">配置与版本</div>
        <nav class="cc-hub-nav" aria-label="配置分区">
          <button
            type="button"
            class="cc-hub-nav-item"
            :class="{ active: activeView === 'credentials' }"
            @click="activeView = 'credentials'"
          >
            <AppIcon name="Key" :size="16" />
            <span>API Key（接口密钥）</span>
            <span class="cc-hub-nav-meta">{{ configuredCredentialCount }}/4</span>
          </button>
          <button
            type="button"
            class="cc-hub-nav-item"
            :class="{ active: activeView === 'fallback' }"
            @click="activeView = 'fallback'"
          >
            <AppIcon name="Connection" :size="16" />
            <span>备用与超时</span>
            <span class="cc-hub-nav-meta">{{ currentDoc.fallbackEnabled ? (currentDoc.fallbackModels?.length || 0) : '关' }}</span>
          </button>
          <button
            type="button"
            class="cc-hub-nav-item"
            :class="{ active: activeView === 'versions' }"
            @click="activeView = 'versions'"
          >
            <AppIcon name="Tickets" :size="16" />
            <span>版本与发布</span>
            <span class="cc-hub-nav-meta">{{ versions.length }}</span>
          </button>
        </nav>

        <div class="cc-hub-sidebar-footer">
          <router-link to="/agent/model-quotas" class="cc-hub-footer-btn">
            <AppIcon name="DataAnalysis" :size="14" />
            <span>用量统计</span>
          </router-link>
          <router-link to="/agent/model-budgets" class="cc-hub-footer-btn">
            <AppIcon name="Tickets" :size="14" />
            <span>企业额度</span>
          </router-link>
        </div>
      </aside>

      <!-- Right Main Workspace -->
      <section class="cc-hub-main">
        <header class="cc-hub-topbar">
          <div class="cc-hub-topbar-left">
            <h2 id="model-config-title" class="cc-hub-title">
              <span
                v-if="currentProviderMeta"
                class="cc-provider-badge"
                :style="{ color: currentProviderMeta.color, background: currentProviderMeta.bg, borderColor: currentProviderMeta.border }"
              >{{ currentProviderMeta.code }}</span>
              <AppIcon v-else :name="sectionMeta.icon" :size="18" />
              <span>{{ sectionMeta.title }}</span>
            </h2>
            <span class="cc-hub-pill" :class="{ accent: !!editor }">
              <i class="cc-status-dot" :class="editor ? 'orange' : 'ok'" />
              {{ editor ? `草稿编辑 · 基于 V${baseRevision}` : `生效 V${activeRevision} · 默认 ${shortModelName(active.document.defaultModel)}` }}
            </span>
            <span class="cc-hub-pill">
              记忆配置
              <StatusBadge domain="memoryConfig" :code="active.memoryState" :label="memoryStates[active.memoryState]" />
            </span>
          </div>

          <div class="cc-hub-topbar-actions">
            <el-select
              id="model-version"
              :model-value="selectedRevision"
              :disabled="busy"
              size="default"
              class="cc-version-select"
              aria-label="查看版本"
              @change="selectVersion"
            >
              <el-option
                v-for="v in versions"
                :key="v.revision"
                :value="v.revision"
                :label="`V${v.revision} · ${statuses[v.status] || v.status}`"
              />
            </el-select>

            <button type="button" class="cc-btn" :disabled="busy" @click="refresh">
              <AppIcon name="Refresh" :size="15" />
              <span>核对状态</span>
            </button>

            <button
              v-if="!editor"
              type="button"
              class="cc-btn cc-btn-primary"
              :disabled="busy"
              @click="editActive"
            >
              <AppIcon name="Edit" :size="15" />
              <span>编辑生效版本</span>
            </button>
            <button
              v-else
              type="button"
              class="cc-btn cc-btn-primary"
              :disabled="busy"
              @click="saveDraft"
            >
              <AppIcon name="DocumentChecked" :size="15" />
              <span>保存为新草稿</span>
            </button>
          </div>
        </header>

        <div class="cc-hub-body">
          <!-- Version Lifecycle Action Strip (for selected DRAFT / VALIDATED / historical version when not editing) -->
          <div v-if="selected && !editor && (selected.status !== 'PUBLISHED' || selected.revision !== activeRevision)" class="cc-banner">
            <div class="cc-banner-copy">
              <strong>V{{ selected.revision }}</strong>
              <StatusBadge domain="modelConfig" :code="selected.status" :label="statuses[selected.status]" />
              <span class="cc-muted">
                {{ Number.isSafeInteger(selected.baseRevision) && selected.baseRevision >= 0 ? `基于 V${selected.baseRevision}` : '来源版本未记录' }}
                · 变更版本 {{ selected.changeVersion ?? '未记录' }}
              </span>
            </div>
            <div class="cc-banner-actions">
              <button v-if="selected.status === 'DRAFT'" type="button" class="cc-btn" :disabled="busy" @click="probe">检查提炼 JSON（结构化格式）兼容性</button>
              <button v-if="selected.status === 'DRAFT'" type="button" class="cc-btn" :disabled="busy" @click="validate">校验草稿</button>
              <button v-if="selected.status === 'VALIDATED'" type="button" class="cc-btn cc-btn-primary" :disabled="busy" @click="publish">发布此版本</button>
              <button v-if="selected.revision !== activeRevision" type="button" class="cc-btn" :disabled="busy" @click="restore">以此版本创建恢复草稿</button>
            </div>
          </div>

          <div v-if="selected?.jsonProbes?.length && !editor" class="cc-settings-card">
            <div v-for="item in selected.jsonProbes" :key="item.requestId" class="cc-settings-row">
              <div class="cc-settings-row-copy">
                <strong>{{ item.modelId }}</strong>
                <small>JSON（结构化数据）格式兼容检查回执（不等同提炼质量评测）</small>
              </div>
              <StatusBadge domain="modelProbe" :code="item.status" :label="probeStates[item.status]" />
            </div>
          </div>

          <!-- Draft Notices -->
          <div v-if="editor && draftDirty" class="cc-banner warn" role="status">
            <span>有尚未保存到服务器的修改，保存为新草稿后仍需校验并发布才会对新任务生效。</span>
            <button type="button" class="cc-btn" :disabled="busy" @click="cancelEdit">放弃修改</button>
          </div>
          <div v-if="editor && baseRevision !== activeRevision" class="cc-banner warn" role="status">
            <span>生效版本已变为 V{{ activeRevision }}，本页仍保留基于 V{{ baseRevision }} 的草稿编辑；请先复制需要保留的内容，再重新编辑生效版本。</span>
          </div>

          <!-- VIEW 1: Provider Models & Inline Provider API-Key -->
          <template v-if="isProviderView">
            <!-- Single Provider API-Key Card -->
            <section v-if="currentProviderKey !== 'all'" class="cc-settings-group" aria-label="供应商 API Key（接口密钥）">
              <h3 class="cc-settings-group-title">
                <span>{{ currentProviderMeta.label }} · API Key（接口密钥）连接凭证</span>
                <span class="cc-tag" :class="active.credentials[currentProviderKey] ? 'teal' : ''">
                  {{ active.credentials[currentProviderKey] ? '已配置' : '未配置或已撤销' }}
                </span>
              </h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>替换 API Key（接口密钥）</strong>
                    <small>仅写入替换值；留空保留现有凭证，服务器不回传明文密钥。</small>
                  </div>
                  <div class="cc-settings-row-control cc-key-controls">
                    <template v-if="editor">
                      <el-input
                        v-model="keys[currentProviderKey]"
                        type="password"
                        show-password
                        autocomplete="new-password"
                        :disabled="busy"
                        :aria-label="`${currentProviderMeta.label} 新 API Key（接口密钥）`"
                        placeholder="留空保留现有凭证"
                        class="cc-key-input"
                      />
                    </template>
                    <button v-else type="button" class="cc-btn" :disabled="busy" @click="editActive">
                      <AppIcon name="Key" :size="14" />
                      <span>编辑草稿以更新密钥</span>
                    </button>
                    <button
                      type="button"
                      class="cc-btn cc-btn-danger-ghost"
                      :disabled="busy || !active.credentials[currentProviderKey]"
                      @click="revoke(currentProviderKey)"
                    >
                      <AppIcon name="Delete" :size="14" />
                      <span>撤销现有密钥</span>
                    </button>
                  </div>
                </div>
              </div>
            </section>

            <!-- Search + Status Filter + Quick Add Model -->
            <div class="cc-toolbar-row">
              <div class="cc-toolbar-left">
                <label class="cc-search-box" aria-label="搜索模型">
                  <AppIcon name="Search" :size="15" />
                  <input v-model="modelQuery" type="text" placeholder="搜索模型名称或编号" />
                  <button v-if="modelQuery" type="button" class="cc-icon-btn" aria-label="清除搜索" @click="modelQuery = ''">
                    <AppIcon name="Close" :size="13" />
                  </button>
                </label>
                <div class="cc-segmented" role="group" aria-label="模型启用筛选">
                  <button type="button" :class="{ active: statusFilter === 'all' }" @click="statusFilter = 'all'">
                    全部 {{ scopedProviderModels.length }}
                  </button>
                  <button type="button" :class="{ active: statusFilter === 'enabled' }" @click="statusFilter = 'enabled'">
                    已启用 {{ scopedProviderModels.filter(m => m.enabled).length }}
                  </button>
                </div>
              </div>
              <span class="cc-muted">新任务使用发布后版本，正在执行的任务保留原版本</span>
            </div>

            <!-- Inline Add Model Bar (edit mode) -->
            <div v-if="editor" class="cc-add-model-bar">
              <el-select v-model="newProvider" aria-label="接入类型" :disabled="busy" class="cc-add-provider-select">
                <el-option v-for="(label, id) in providers" :key="id" :value="id" :label="label" />
              </el-select>
              <el-input
                v-model="newModel"
                placeholder="输入供应商模型名（例如 qwen3.5-plus、deepseek-chat）"
                aria-label="新模型名称"
                :disabled="busy"
                maxlength="128"
                @keydown.enter.prevent="addModel"
              />
              <button type="button" class="cc-btn cc-btn-primary" :disabled="busy || !newModel.trim()" @click="addModel">
                <AppIcon name="Plus" :size="15" />
                <span>添加模型</span>
              </button>
            </div>

            <!-- CC Switch Model Cards -->
            <div v-if="filteredModels.length" class="cc-card-list" role="list" aria-label="模型列表">
              <article
                v-for="model in filteredModels"
                :key="model.id"
                class="cc-provider-card"
                :class="{
                  'is-default': currentDoc.defaultModel === model.id,
                  'is-disabled': !model.enabled
                }"
                role="listitem"
              >
                <div class="cc-provider-card-main">
                  <span
                    class="cc-provider-badge lg"
                    :style="badgeStyle(model.id)"
                    aria-hidden="true"
                  >{{ providerMeta(model.id).code }}</span>
                  <div class="cc-provider-card-copy">
                    <div class="cc-provider-card-title">
                      <span>{{ stripProviderPrefix(model.id) }}</span>
                      <span v-if="currentDoc.defaultModel === model.id" class="cc-tag orange">默认模型</span>
                      <span v-if="currentDoc.memoryModel === model.id" class="cc-tag teal">记忆提炼</span>
                      <span v-if="fallbackPosition(model.id) >= 0" class="cc-tag blue">备用 #{{ fallbackPosition(model.id) + 1 }}</span>
                      <span v-if="liveModelMeta(model.id)?.sharedFreeTier" class="cc-tag">共享免费</span>
                      <span
                        v-if="liveCircuitBadge(model.id)"
                        class="cc-tag"
                        :class="liveCircuitBadge(model.id).tone === 'warning' ? 'warn' : ''"
                      >{{ liveCircuitBadge(model.id).label }}</span>
                    </div>
                    <div class="cc-provider-card-sub">
                      <span>{{ modelProviderLabel(model.id) }}</span>
                      <span>·</span>
                      <code>{{ model.id }}</code>
                      <template v-if="liveModelMeta(model.id)?.protocol">
                        <span>·</span>
                        <span>{{ protocolLabel(liveModelMeta(model.id).protocol) }}</span>
                      </template>
                    </div>
                  </div>
                </div>

                <div class="cc-provider-card-actions">
                  <template v-if="editor">
                    <button
                      v-if="model.enabled && currentDoc.defaultModel !== model.id"
                      type="button"
                      class="cc-btn"
                      :disabled="busy"
                      @click="editor.defaultModel = model.id"
                    >设为默认</button>
                    <button
                      v-if="model.enabled && canToggleFallback(model.id)"
                      type="button"
                      class="cc-btn"
                      :disabled="busy"
                      @click="toggleFallback(model.id)"
                    >{{ fallbackPosition(model.id) >= 0 ? '移出备用' : '+ 备用' }}</button>
                    <el-switch
                      v-model="model.enabled"
                      :disabled="busy"
                      :aria-label="`启用 ${model.id}`"
                      @change="onModelEnabledChange(model)"
                    />
                    <button
                      type="button"
                      class="cc-icon-btn"
                      :disabled="busy || editor.models.length === 1"
                      :aria-label="`从草稿移出 ${model.id}`"
                      title="从草稿移出"
                      @click="removeModelById(model.id)"
                    >
                      <AppIcon name="Delete" :size="15" />
                    </button>
                  </template>
                  <template v-else>
                    <span class="cc-tag" :class="model.enabled ? 'teal' : ''">
                      {{ model.enabled ? '已启用' : '已停用' }}
                    </span>
                    <button type="button" class="cc-icon-btn" title="进入草稿编辑" aria-label="进入草稿编辑" :disabled="busy" @click="editActive">
                      <AppIcon name="Edit" :size="15" />
                    </button>
                  </template>
                </div>
              </article>
            </div>
            <div v-else class="cc-empty-box">
              <p>{{ modelQuery ? '没有匹配的模型，请调整关键词。' : '该供应商下暂无已登记模型。' }}</p>
              <button v-if="!editor" type="button" class="cc-btn cc-btn-primary" @click="editActive">编辑生效版本并添加模型</button>
            </div>
          </template>

          <!-- VIEW 2: API Key Credentials Center -->
          <template v-else-if="activeView === 'credentials'">
            <section class="cc-settings-group" aria-labelledby="config-credentials-heading">
              <h3 id="config-credentials-heading" class="cc-settings-group-title">供应商 API Key（接口密钥）凭证</h3>
              <p class="cc-muted">仅写入替换值。留空保留现有凭证，服务器不回传明文密钥，浏览器也不缓存任何凭证。</p>
              <div class="cc-settings-card">
                <div v-for="(label, id) in providers" :key="id" class="cc-settings-row">
                  <div class="cc-settings-row-copy cc-cred-copy">
                    <span
                      class="cc-provider-badge"
                      :style="{ color: providerMeta(id).color, background: providerMeta(id).bg, borderColor: providerMeta(id).border }"
                    >{{ providerMeta(id).code }}</span>
                    <div>
                      <strong>
                        {{ label }}
                        <span class="cc-tag" :class="active.credentials[id] ? 'teal' : ''">
                          {{ active.credentials[id] ? '已配置' : '未配置或已撤销' }}
                        </span>
                      </strong>
                      <small>{{ providerMeta(id).protocolHint }}</small>
                    </div>
                  </div>
                  <div class="cc-settings-row-control cc-key-controls">
                    <el-input
                      v-if="editor"
                      v-model="keys[id]"
                      type="password"
                      show-password
                      autocomplete="new-password"
                      :disabled="busy"
                      :aria-label="`${label} 新 API Key（接口密钥）`"
                      placeholder="留空保留现有凭证"
                      class="cc-key-input"
                    />
                    <button v-else type="button" class="cc-btn" :disabled="busy" @click="editActive">
                      <AppIcon name="Edit" :size="14" />
                      <span>编辑替换</span>
                    </button>
                    <button
                      type="button"
                      class="cc-btn cc-btn-danger-ghost"
                      :disabled="busy || !active.credentials[id]"
                      @click="revoke(id)"
                    >
                      <AppIcon name="Delete" :size="14" />
                      <span>撤销现有密钥</span>
                    </button>
                  </div>
                </div>
              </div>
            </section>
          </template>

          <!-- VIEW 3: Fallback & Timeout Policies -->
          <template v-else-if="activeView === 'fallback'">
            <div v-if="!editor" class="cc-banner">
              <span>当前正在查看 <strong>V{{ selected?.revision }}</strong> 的只读策略。</span>
              <button type="button" class="cc-btn cc-btn-primary" :disabled="busy" @click="editActive">基于 V{{ activeRevision }} 编辑策略</button>
            </div>

            <section class="cc-settings-group" aria-labelledby="config-routing-heading">
              <h3 id="config-routing-heading" class="cc-settings-group-title">默认模型与记忆提炼</h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>默认对话模型</strong>
                    <small>新发起的对话与任务默认调用此模型</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-select v-if="editor" v-model="editor.defaultModel" :disabled="busy" aria-label="默认模型" class="cc-select-wide">
                      <el-option v-for="m in enabled" :key="m.id" :value="m.id" :label="m.id" />
                    </el-select>
                    <span v-else class="cc-readonly-val">{{ currentDoc.defaultModel }}</span>
                  </div>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>记忆提炼候选模型</strong>
                    <small>更换连接后须保存草稿并通过 JSON（结构化格式）兼容检查，才能发布</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-select v-if="editor" v-model="editor.memoryModel" :disabled="busy" aria-label="提炼候选模型" class="cc-select-wide">
                      <el-option v-for="m in memoryCandidates" :key="m.id" :value="m.id" :label="m.id" />
                    </el-select>
                    <span v-else class="cc-readonly-val">{{ currentDoc.memoryModel }}</span>
                  </div>
                </div>
              </div>
            </section>

            <section class="cc-settings-group">
              <h3 class="cc-settings-group-title">超时与输出上限</h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>单次请求总超时（毫秒）</strong>
                    <small>范围 1,000 – 3,600,000 ms</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-input-number v-if="editor" v-model="editor.timeoutMs" :min="1000" :max="3600000" :step="1000" :disabled="busy" />
                    <span v-else class="cc-readonly-val">{{ currentDoc.timeoutMs }} ms</span>
                  </div>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>首响应超时阈值（毫秒）</strong>
                    <small>超过该时长未返回首段内容将按备用策略处理</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-input-number v-if="editor" v-model="editor.firstTokenTimeoutMs" :min="1000" :max="editor.timeoutMs" :step="1000" :disabled="busy" />
                    <span v-else class="cc-readonly-val">{{ currentDoc.firstTokenTimeoutMs }} ms</span>
                  </div>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>最大输出 Token（词元）</strong>
                    <small>单轮响应的最大生成 Token（词元）上限（16 – 65,536）</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-input-number v-if="editor" v-model="editor.maxOutputTokens" :min="16" :max="65536" :disabled="busy" />
                    <span v-else class="cc-readonly-val">{{ currentDoc.maxOutputTokens }}</span>
                  </div>
                </div>
              </div>
            </section>

            <section class="cc-settings-group">
              <h3 class="cc-settings-group-title">自动备用降级</h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>供应商备用切换</strong>
                    <small>{{ allowedFallbackModels ? '自动切换仅可使用共享免费层型号' : '主模型限流或熔断时按下方顺序自动切换' }}</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-switch v-if="editor" v-model="editor.fallbackEnabled" :disabled="busy" aria-label="启用备用模型" />
                    <span v-else class="cc-tag" :class="currentDoc.fallbackEnabled ? 'orange' : ''">
                      {{ currentDoc.fallbackEnabled ? '已启用' : '已停用' }}
                    </span>
                  </div>
                </div>
                <div class="cc-settings-row cc-fallback-panel">
                  <div class="cc-fallback-inner">
                    <ol v-if="currentDoc.fallbackModels?.length" class="cc-fallback-list">
                      <li v-for="(id, index) in currentDoc.fallbackModels" :key="id">
                        <span class="cc-fallback-index">{{ index + 1 }}</span>
                        <span class="cc-provider-badge" :style="badgeStyle(id)">{{ providerMeta(id).code }}</span>
                        <span class="cc-fallback-id">{{ id }}</span>
                        <div v-if="editor" class="cc-fallback-btns">
                          <button type="button" class="cc-icon-btn" :disabled="busy || index === 0" :aria-label="`上移 ${id}`" @click="moveFallback(index, -1)">
                            <AppIcon name="ArrowUp" :size="14" />
                          </button>
                          <button type="button" class="cc-icon-btn" :disabled="busy || index === editor.fallbackModels.length - 1" :aria-label="`下移 ${id}`" @click="moveFallback(index, 1)">
                            <AppIcon name="ArrowDown" :size="14" />
                          </button>
                          <button type="button" class="cc-icon-btn" :disabled="busy" :aria-label="`移出备用 ${id}`" @click="editor.fallbackModels.splice(index, 1)">
                            <AppIcon name="Close" :size="14" />
                          </button>
                        </div>
                      </li>
                    </ol>
                    <p v-else class="cc-muted">尚未设置备用模型</p>
                    <div v-if="editor" class="cc-fallback-add">
                      <el-select
                        v-model="fallbackToAdd"
                        placeholder="选择要追加的备用模型"
                        aria-label="追加备用模型"
                        :disabled="busy || !availableFallbacks.length"
                        class="cc-select-wide"
                        @change="addFallback"
                      >
                        <el-option v-for="m in availableFallbacks" :key="m.id" :value="m.id" :label="m.id" />
                      </el-select>
                    </div>
                  </div>
                </div>
              </div>
            </section>
          </template>

          <!-- VIEW 4: Version Review, Diff & Audit History -->
          <template v-else-if="activeView === 'versions'">
            <section v-if="selected" class="cc-settings-group" aria-label="所选版本配置">
              <h3 class="cc-settings-group-title">V{{ selected.revision }} 版本快照</h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy"><strong>默认模型</strong></div>
                  <span class="cc-readonly-val">{{ selected.document.defaultModel }}</span>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy"><strong>记忆提炼模型</strong></div>
                  <span class="cc-readonly-val">{{ selected.document.memoryModel }}</span>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy"><strong>备用切换与顺序</strong></div>
                  <div class="cc-readonly-val">
                    {{ selected.document.fallbackEnabled ? '启用' : '停用' }}
                    <ModelConfigValue field="fallbackModels" :value="selected.document.fallbackModels" label="所选版本备用顺序" />
                  </div>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy"><strong>总超时 / 首响应超时 / 最大输出</strong></div>
                  <span class="cc-readonly-val">{{ selected.document.timeoutMs }} ms / {{ selected.document.firstTokenTimeoutMs }} ms / {{ selected.document.maxOutputTokens }}</span>
                </div>
              </div>
              <details class="cc-recorded-models">
                <summary>查看 V{{ selected.revision }} 全部已登记模型（{{ selected.document.models.length }} 个）</summary>
                <ModelConfigValue field="models" :value="selected.document.models" label="所选版本模型登记" />
              </details>
              <ModelConfigDiff :before="active.document" :after="editor || selected.document" :next-label="editor ? '本次草稿值' : `V${selected.revision} 值`">
                <p v-if="editor && Object.values(keys).some(Boolean)">包含 API Key 凭证替换，值已隐藏</p>
              </ModelConfigDiff>
            </section>
            <ResourceChangeHistory
              v-if="user.capabilities?.changeHistory && selected"
              resource-type="LLM_CONFIGURATION"
              :resource-id="selected.revision"
              domain="MODEL_CONFIG"
              compact
            />
          </template>

          <!-- Sticky Draft Save Bar -->
          <footer v-if="editor" class="cc-draft-footer">
            <div class="cc-draft-footer-left">
              <AppIcon name="DocumentChecked" :size="16" />
              <span>保存为新草稿后，当前生效版本 V{{ activeRevision }} 不会立即改变，仍需校验并确认发布。</span>
            </div>
            <div class="cc-draft-footer-actions">
              <button type="button" class="cc-btn" :disabled="busy" @click="activeView = 'versions'">核对改动对比（Diff）</button>
              <button type="button" class="cc-btn" :disabled="busy" @click="cancelEdit">取消编辑</button>
              <button type="button" class="cc-btn cc-btn-primary" :disabled="busy" @click="saveDraft">
                <AppIcon name="DocumentChecked" :size="15" />
                <span>保存为新草稿</span>
              </button>
            </div>
          </footer>
        </div>
      </section>
    </div>

    <CollectionEmptyState
      v-else
      :loading="busy"
      :error="error"
      empty-title="模型配置尚未读取"
      empty-description="请核对当前账号授权及服务状态，读取成功后再操作供应商与模型配置。"
      @retry="refresh"
    />
  </section>
</template>

<script setup>
import { computed, onMounted, ref, onBeforeUnmount } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { captureAccountRequest } from '@/api/request'
import { readModelConfiguration } from '@/utils/modelConfigResponse'
import {
  providerMeta,
  protocolLabel,
  stripProviderPrefix,
  summarizeProviders,
  filterModelsByProviderAndQuery,
  fallbackIndexOf
} from '@/utils/ccSwitchProviders'
import { agentModelCircuit } from '@/utils/agentCatalogPresentation'
import AppIcon from '@/components/AppIcon.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import CollectionEmptyState from '@/components/CollectionEmptyState.vue'
import ModelConfigDiff from '@/components/chat/ModelConfigDiff.vue'
import ModelConfigValue from '@/components/chat/ModelConfigValue.vue'
import ResourceChangeHistory from '@/components/ResourceChangeHistory.vue'
import { useResourceChanges } from '@/composables/useResourceChanges'
import { useUserStore } from '@/stores/user'
import '@/assets/cc-switch-hub.css'

const request = captureAccountRequest()
const user = useUserStore()

const providers = {
  dashscope: '阿里云百炼（DashScope）',
  deepseek: 'DeepSeek（深度求索直连）',
  openai: 'OpenAI（灵算响应接口）',
  gemini: 'Google Gemini（谷歌双子座）'
}
function modelProviderLabel(id) {
  const prefix = typeof id === 'string' ? id.split(':', 1)[0] : ''
  return prefix === 'openai-official' ? providers.openai : providers[prefix] || '接入类型未识别'
}
function shortModelName(id) {
  return stripProviderPrefix(id || '') || '未选择'
}
function badgeStyle(id) {
  const meta = providerMeta(id)
  return { color: meta.color, background: meta.bg, borderColor: meta.border }
}

const statuses = { DRAFT: '待校验', VALIDATED: '已校验，待发布', PUBLISHED: '已发布', RETIRED: '历史版本' }
const memoryStates = { ENVIRONMENT: '沿用部署配置', PENDING: '应用中，需核对', APPLIED: '已应用' }
const probeStates = { PASSED: '格式兼容通过', FAILED: '未通过，不自动重试', STARTED: '结果待核对，不自动重试' }

const versions = ref([])
const activeRevision = ref(0)
const selectedRevision = ref(0)
const editor = ref(null)
const baseRevision = ref(0)
const available = ref(false)
const allowedFallbackModels = ref(null)
const liveCatalogModels = ref([])

const keys = ref({ dashscope: '', deepseek: '', openai: '', gemini: '' })
const busy = ref(false)
const error = ref('')
const notice = ref('')
const newProvider = ref('dashscope')
const newModel = ref('')
const fallbackToAdd = ref('')
const editorBaseline = ref('')

// CC Switch navigation state
const activeView = ref('provider:all')
const modelQuery = ref('')
const statusFilter = ref('all')

const active = computed(() => versions.value.find(v => v.revision === activeRevision.value))
const selected = computed(() => versions.value.find(v => v.revision === selectedRevision.value))
const currentDoc = computed(() => editor.value || selected.value?.document || active.value?.document || { models: [], fallbackModels: [] })
const activeModelList = computed(() => currentDoc.value.models || [])
const enabled = computed(() => editor.value?.models.filter(m => m.enabled) || [])

const liveModelMap = computed(() => new Map(liveCatalogModels.value.map(item => [item.id, item])))
function liveModelMeta(id) {
  return liveModelMap.value.get(id) || null
}
function liveCircuitBadge(id) {
  const item = liveModelMeta(id)
  if (!item || !item.healthState || item.healthState === 'CLOSED') return null
  return agentModelCircuit(item)
}

const providerSummaries = computed(() => {
  const merged = activeModelList.value.map(m => ({
    ...m,
    healthState: liveModelMeta(m.id)?.healthState
  }))
  return summarizeProviders({
    models: merged,
    credentials: active.value?.credentials || {},
    fallbackModels: currentDoc.value.fallbackModels || [],
    defaultModel: currentDoc.value.defaultModel || ''
  })
})

const configuredCredentialCount = computed(() =>
  Object.keys(providers).filter(id => active.value?.credentials?.[id]).length
)

const isProviderView = computed(() => activeView.value.startsWith('provider:'))
const currentProviderKey = computed(() => (isProviderView.value ? activeView.value.slice('provider:'.length) : 'all'))
const currentProviderMeta = computed(() => (currentProviderKey.value !== 'all' ? providerMeta(currentProviderKey.value) : null))

const sectionMeta = computed(() => {
  if (currentProviderMeta.value) return { title: currentProviderMeta.value.label, icon: 'Cpu' }
  if (activeView.value === 'credentials') return { title: 'API Key（接口密钥）凭证', icon: 'Key' }
  if (activeView.value === 'fallback') return { title: '备用与超时策略', icon: 'Connection' }
  if (activeView.value === 'versions') return { title: '版本与发布记录', icon: 'Tickets' }
  return { title: '全部供应商', icon: 'Cpu' }
})

const scopedProviderModels = computed(() =>
  filterModelsByProviderAndQuery(activeModelList.value, { provider: currentProviderKey.value })
)

const filteredModels = computed(() =>
  filterModelsByProviderAndQuery(activeModelList.value, {
    provider: currentProviderKey.value,
    query: modelQuery.value,
    mode: statusFilter.value
  })
)

function selectProviderTab(key) {
  activeView.value = 'provider:' + key
  if (providers[key]) newProvider.value = key
}

function fallbackPosition(modelId) {
  return fallbackIndexOf(modelId, currentDoc.value.fallbackModels)
}

function canToggleFallback(modelId) {
  if (fallbackPosition(modelId) >= 0) return true
  if (!allowedFallbackModels.value) return true
  return allowedFallbackModels.value.includes(modelId)
}

function toggleFallback(modelId) {
  if (!editor.value) return
  const idx = editor.value.fallbackModels.indexOf(modelId)
  if (idx >= 0) editor.value.fallbackModels.splice(idx, 1)
  else if (canToggleFallback(modelId)) editor.value.fallbackModels.push(modelId)
}

function onModelEnabledChange(model) {
  if (!editor.value || model.enabled) return
  editor.value.fallbackModels = editor.value.fallbackModels.filter(id => id !== model.id)
}

const memoryCandidates = computed(() => {
  const candidates = enabled.value.filter(m => /^(dashscope|deepseek|gemini):/.test(m.id))
  const inherited = active.value?.document.memoryModel
  if (inherited && !editor.value?.models.some(m => m.id === inherited)) return [{ id: inherited }, ...candidates]
  return candidates
})

const availableFallbacks = computed(() =>
  enabled.value.filter(
    m =>
      !editor.value.fallbackModels.includes(m.id) &&
      (!allowedFallbackModels.value || allowedFallbackModels.value.includes(m.id))
  )
)

const draftDirty = computed(
  () =>
    !!editor.value &&
    (JSON.stringify(editor.value) !== editorBaseline.value ||
      Object.values(keys.value).some(Boolean) ||
      !!newModel.value.trim())
)

const { changed: modelChanged } = useResourceChanges({
  resourceType: 'LLM_CONFIGURATION',
  domains: ['MODEL_CONFIG'],
  isEditing: () => busy.value || draftDirty.value,
  refresh
})

async function refreshModelLatest() {
  if (busy.value) return
  await refresh()
  if (available.value) modelChanged.value = false
}

// Only in-memory request receipts; never store credentials in browser storage.
const pending = new Map()
function clearKeys() {
  keys.value = { dashscope: '', deepseek: '', openai: '', gemini: '' }
}

async function command(path, payload) {
  if (!available.value) throw Error('模型配置尚未核对')
  const bytes = new TextEncoder().encode(JSON.stringify([path, payload]))
  const hash = Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', bytes)), n => n.toString(16).padStart(2, '0')).join('')
  if (!pending.has(hash)) pending.set(hash, crypto.randomUUID())
  return (
    await request.post('/api/agent/model-config' + path, { ...payload, requestId: pending.get(hash) }, {
      headers: { 'X-Model-Action': 'update' },
      timeout: 25000
    })
  ).data
}

async function readLiveCatalog() {
  try {
    const res = await request.get('/agui/models')
    if (Array.isArray(res.data?.models)) liveCatalogModels.value = res.data.models
  } catch {
    // Live catalog health is supplementary; never blocks configuration view.
  }
}

async function readVersions() {
  try {
    const data = readModelConfiguration((await request.get('/api/agent/model-config')).data)
    versions.value = data.versions
    allowedFallbackModels.value = data.allowedFallbackModels ?? null
    activeRevision.value = data.activeRevision
    if (!selectedRevision.value || !versions.value.some(v => v.revision === selectedRevision.value)) {
      selectedRevision.value = data.activeRevision
    }
    available.value = true
  } catch (err) {
    available.value = false
    clearKeys()
    throw err
  }
}

async function refresh() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await Promise.all([readVersions(), readLiveCatalog()])
    notice.value = '已核对服务器配置状态，未重复提交操作'
  } catch (e) {
    error.value = e.response?.data?.message || '模型管理暂不可用，请核对主管权限、服务开关及前后端版本'
  } finally {
    busy.value = false
  }
}

function loadActiveEditor() {
  if (!active.value) return
  baseRevision.value = activeRevision.value
  selectedRevision.value = activeRevision.value
  editor.value = JSON.parse(JSON.stringify(active.value.document))
  editorBaseline.value = JSON.stringify(editor.value)
  newModel.value = ''
  fallbackToAdd.value = ''
  if (currentProviderKey.value !== 'all' && providers[currentProviderKey.value]) {
    newProvider.value = currentProviderKey.value
  }
  clearKeys()
}

async function confirmDiscard() {
  if (!draftDirty.value) return true
  try {
    await ElMessageBox.confirm(
      '当前模型策略或新凭证尚未保存，继续将丢弃本页修改。凭证不会保存在浏览器中。',
      '离开未保存的配置',
      { type: 'warning', confirmButtonText: '丢弃修改', cancelButtonText: '继续编辑' }
    )
    return true
  } catch {
    return false
  }
}

async function editActive() {
  if (busy.value || !(await confirmDiscard())) return
  loadActiveEditor()
}

async function cancelEdit() {
  if (busy.value || !(await confirmDiscard())) return
  editor.value = null
  editorBaseline.value = ''
  newModel.value = ''
  fallbackToAdd.value = ''
  clearKeys()
}

async function selectVersion(revision) {
  if (busy.value || revision === selectedRevision.value || !(await confirmDiscard())) return
  selectedRevision.value = revision
  clearKeys()
  editor.value = null
  editorBaseline.value = ''
  newModel.value = ''
  fallbackToAdd.value = ''
}

function addModel() {
  if (!editor.value) return
  const name = newModel.value.trim()
  if (!/^[A-Za-z0-9][A-Za-z0-9._/\-]{0,127}$/.test(name)) {
    error.value = '模型名格式无效'
    return
  }
  const id = (newProvider.value === 'openai' ? 'openai-official' : newProvider.value) + ':' + name
  if (editor.value.models.some(m => m.id === id)) {
    error.value = '此模型已登记'
    return
  }
  editor.value.models.push({ id, enabled: true })
  newModel.value = ''
  error.value = ''
}

function removeModelById(id) {
  if (!editor.value || editor.value.models.length <= 1) return
  const index = editor.value.models.findIndex(m => m.id === id)
  if (index < 0) return
  editor.value.models.splice(index, 1)
  editor.value.fallbackModels = editor.value.fallbackModels.filter(item => item !== id)
}

function addFallback(id) {
  if (availableFallbacks.value.some(model => model.id === id)) editor.value.fallbackModels.push(id)
  fallbackToAdd.value = ''
}

function moveFallback(index, offset) {
  const list = editor.value.fallbackModels
  ;[list[index], list[index + offset]] = [list[index + offset], list[index]]
}

async function run(action, success) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await action()
    await Promise.all([readVersions(), readLiveCatalog()])
    notice.value = success
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      error.value = e.response?.data?.message || '操作结果尚未核对，请先核对服务器版本状态；不会自动重试'
    }
  } finally {
    busy.value = false
  }
}

async function saveDraft() {
  if (busy.value || !editor.value) return
  const apiKeys = Object.fromEntries(Object.entries(keys.value).filter(([, value]) => value))
  await run(async () => {
    const saved = await command('/drafts', { baseRevision: baseRevision.value, document: editor.value, apiKeys })
    selectedRevision.value = saved.revision
    editor.value = null
    editorBaseline.value = ''
    newModel.value = ''
    fallbackToAdd.value = ''
  }, '草稿已保存，校验并确认发布后生效')
  clearKeys()
}

function sameSelection(revision) {
  if (!busy.value && selected.value?.revision === revision) return true
  notice.value = '查看的版本已变化，本次确认未提交，请核对后重新操作'
  return false
}

async function probe() {
  const revision = selected.value?.revision
  const modelId = selected.value?.document.memoryModel
  if (busy.value || !revision) return
  try {
    await ElMessageBox.confirm(
      `向 V${revision} 的提炼模型 ${modelId} 发送一次短 JSON 请求，可能消耗供应商额度。失败或断网不会自动重试。`,
      '单次兼容检查',
      { confirmButtonText: '确认单次检查', cancelButtonText: '取消' }
    )
    if (sameSelection(revision)) await run(() => command(`/${revision}/json-probe`, { modelId }), '检查已结束，请查看版本检查回执')
  } catch {}
}

async function validate() {
  await run(() => command(`/${selected.value.revision}/validate`, {}), '草稿已校验，请审阅配置后发布')
}

async function publish() {
  const revision = selected.value?.revision
  if (busy.value || !revision) return
  try {
    await ElMessageBox.confirm(
      `发布 V${revision}？新任务使用此配置，原任务继续使用已固定的版本。`,
      '发布模型配置',
      { confirmButtonText: `发布 V${revision}`, cancelButtonText: '继续审阅' }
    )
    if (sameSelection(revision)) await run(() => command(`/${revision}/publish`, {}), '模型配置已发布，请核对记忆配置应用状态')
  } catch {}
}

async function restore() {
  const revision = selected.value?.revision
  if (busy.value || !revision || !(await confirmDiscard()) || !sameSelection(revision)) return
  await run(async () => {
    const saved = await command(`/${revision}/restore`, { baseRevision: activeRevision.value })
    selectedRevision.value = saved.revision
    editor.value = null
    editorBaseline.value = ''
    newModel.value = ''
    fallbackToAdd.value = ''
    clearKeys()
  }, '已创建恢复草稿，沿用当前凭证，仍须校验发布')
}

async function revoke(provider) {
  const revision = activeRevision.value
  if (busy.value) return
  try {
    await ElMessageBox.confirm(
      `撤销${providers[provider]}当前 Key？引用此凭证的历史任务也将无法继续调用，请先核对影响。`,
      '撤销连接凭证',
      { type: 'warning', confirmButtonText: '撤销现有 Key', cancelButtonText: '保留凭证' }
    )
    if (busy.value || revision !== activeRevision.value) {
      notice.value = '生效版本已变化，本次撤销未提交，请重新核对'
      return
    }
    await run(() => command(`/credentials/${provider}/revoke`, { revision }), '凭证已撤销，请配置替换值并发布')
  } catch {}
}

onBeforeRouteLeave(async () => {
  if (busy.value) {
    notice.value = '正在等待配置操作回执，请先留在本页核对结果'
    return false
  }
  return await confirmDiscard()
})

onMounted(refresh)
onBeforeUnmount(() => {
  clearKeys()
  pending.clear()
})
</script>

<style scoped>
.model-config-page {
  width: 100%;
  max-width: 1240px;
  margin: 0 auto;
}
.cc-top-alert {
  margin-bottom: 14px;
}
.cc-nav-ellipsis {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cc-version-select {
  width: 196px;
}
.cc-banner-copy {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.cc-banner-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.cc-muted {
  color: var(--cc-ink-muted);
  font-size: 12.5px;
  margin: 0;
}
.cc-toolbar-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
}
.cc-toolbar-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.cc-add-model-bar {
  display: grid;
  grid-template-columns: 170px minmax(0, 1fr) auto;
  gap: 8px;
  padding: 12px;
  border: 1px dashed var(--cc-border-strong);
  border-radius: var(--cc-radius-md);
  background: var(--cc-subtle-bg);
}
.cc-add-provider-select {
  width: 100%;
}
.cc-provider-card-sub code {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: var(--cc-ink-secondary);
}
.cc-cred-copy {
  display: flex;
  align-items: center;
  gap: 12px;
}
.cc-cred-copy strong {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.cc-key-controls {
  flex-wrap: wrap;
}
.cc-key-input {
  width: min(260px, 60vw);
}
.cc-select-wide {
  width: min(320px, 70vw);
}
.cc-readonly-val {
  font-size: 13.5px;
  font-weight: 550;
  color: var(--cc-ink);
  overflow-wrap: anywhere;
}
.cc-fallback-panel {
  align-items: stretch;
}
.cc-fallback-inner {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.cc-fallback-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cc-fallback-list li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  border: 1px solid var(--cc-border);
  border-radius: var(--cc-radius-sm);
  background: var(--cc-subtle-bg);
}
.cc-fallback-index {
  display: inline-grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  background: var(--cc-orange-soft);
  color: #c2410c;
  font-size: 12px;
  font-weight: 700;
  flex-shrink: 0;
}
.cc-fallback-id {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  overflow-wrap: anywhere;
}
.cc-fallback-btns {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}
.cc-fallback-add {
  padding-top: 4px;
}
.cc-recorded-models {
  font-size: 13.5px;
  color: var(--cc-ink-secondary);
}
.cc-recorded-models summary {
  cursor: pointer;
  margin-bottom: 8px;
}
.cc-empty-box {
  padding: 36px 20px;
  text-align: center;
  border: 1px dashed var(--cc-border);
  border-radius: var(--cc-radius-md);
  color: var(--cc-ink-muted);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
}
.cc-empty-box p {
  margin: 0;
}
.cc-draft-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 14px 18px;
  border: 1px solid var(--cc-orange-border);
  border-radius: var(--cc-radius-md);
  background: var(--cc-orange-soft);
  margin-top: 8px;
}
.cc-draft-footer-left {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #9a3412;
  font-size: 13px;
}
.cc-draft-footer-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
@media (max-width: 680px) {
  .cc-add-model-bar {
    grid-template-columns: 1fr;
  }
  .cc-version-select {
    width: 100%;
  }
}
</style>
