<template>
  <section class="knowledge-page knowledge-admin">
    <header class="knowledge-heading">
      <div>
        <h2>{{ $t('m.KA_Title') }}</h2>
        <p>{{ $t('m.KA_Subtitle') }}</p>
      </div>
      <div v-if="canMaintain" class="knowledge-actions">
        <el-button type="primary" icon="el-icon-plus" :disabled="saving || busy" @click="createNewFromHeader">{{ $t('m.KA_New_Document') }}</el-button>
      </div>
    </header>
    <el-alert v-if="!canMaintain" :title="$t('m.KA_No_Permission')" type="info" :closable="false" />
    <template v-else>
      <el-alert v-if="indexConfigured === false" :title="$t('m.KA_Index_Not_Ready')" type="info" :closable="false" show-icon />
      <el-tabs v-model="activeTab" class="knowledge-admin-tabs">
        <el-tab-pane :label="$t('m.KA_Tab_Documents')" name="documents">
          <div class="knowledge-admin-layout">
            <aside class="knowledge-surface" :aria-label="$t('m.KA_List_Aria')">
              <form class="knowledge-toolbar" @submit.prevent="page=1;loadList()"><el-input v-model="keyword" :placeholder="$t('m.KA_Search_PH')" clearable maxlength="200" /><el-button native-type="submit" icon="el-icon-search" /></form>
              <p v-if="listError" class="knowledge-error" role="alert">{{ listError }}<el-button type="text" @click="loadList">{{ $t('m.KA_Retry') }}</el-button></p>
              <p v-if="listLoading" class="knowledge-muted" role="status"><i class="el-icon-loading" /> {{ $t('m.KA_Loading_List') }}</p>
              <div v-else-if="!items.length && !listError" class="knowledge-empty"><i class="el-icon-folder-opened" /><h3>{{ keyword ? $t('m.KA_Empty_Match') : $t('m.KA_Empty_Title') }}</h3><p>{{ $t('m.KA_Empty_Hint') }}</p></div>
              <div class="knowledge-admin-list"><button v-for="item in items" :key="item.id" type="button" :class="['knowledge-admin-row', { selected: selectedId === item.id }]" :aria-current="selectedId === item.id ? 'true' : null" :disabled="saving || busy" @click="openDocument(item.id)"><strong>{{ item.title }}</strong><span>{{ item.visibility === 'PUBLIC' ? $t('m.KA_Vis_Public') : $t('m.KA_Vis_Admin') }}<span>{{ item.publishedVersion ? $t('m.KA_Published_Ver', { v: item.publishedVersion }) : $t('m.KA_Unpublished') }}</span></span><small>{{ $t('m.KA_Latest_Ver', { v: item.latestVersion }) }}</small></button></div>
              <el-pagination v-if="total > 20" small layout="prev, pager, next" :total="total" :page-size="20" :current-page="page" @current-change="page=$event;loadList()" />
              <el-button type="text" icon="el-icon-refresh" :disabled="listLoading" @click="loadList">{{ $t('m.KA_Refresh_List') }}</el-button>
            </aside>
            <section ref="editor" class="knowledge-surface knowledge-admin-editor" :aria-label="$t('m.KA_Editor_Aria')">
              <div v-if="!formOpen && !detailLoading" class="knowledge-empty"><i class="el-icon-document" /><h3>{{ $t('m.KA_Start_Title') }}</h3><p>{{ $t('m.KA_Start_Hint') }}</p></div>
              <div v-if="detailLoading" class="knowledge-empty" role="status"><i class="el-icon-loading" />{{ $t('m.KA_Loading_Version') }}</div>
              <p v-if="error && !pdfFile" class="knowledge-error" role="alert">{{ error }}</p>
              <template v-if="formOpen && !detailLoading">
                <div class="knowledge-editor-heading"><h3>{{ selectedId ? $t('m.KA_Edit_Doc') : $t('m.KA_New_Doc') }}</h3><el-button type="text" :disabled="saving || busy" @click="closeEditor">{{ $t('m.KA_Collapse_Edit') }}</el-button></div>
                <el-alert v-if="conflict" :title="$t('m.KA_Conflict_Alert')" type="warning" :closable="false"><el-button type="text" @click="openDocument(selectedId)">{{ $t('m.KA_Reload') }}</el-button></el-alert>
                <template v-if="detail">
                  <div class="knowledge-meta-bar">
                    <div class="knowledge-meta-group">
                      <el-select id="knowledge-version" size="small" class="knowledge-meta-version" :value="selectedVersion" :disabled="saving || busy" :aria-label="$t('m.KA_View_Version')" @change="selectVersion">
                        <el-option v-for="version in detail.versions" :key="version.version" :value="version.version" :label="'v'+version.version+' · '+stateLabel(version)" />
                      </el-select>
                      <el-select size="small" class="knowledge-meta-visibility" :value="detail.visibility" :title="$t('m.KA_Visibility_Hint')" :disabled="saving || busy || dirty || conflict" :aria-label="$t('m.KA_Visibility_Label')" @change="changeVisibility">
                        <el-option :label="$t('m.KA_Vis_Admin')" value="ADMIN" />
                        <el-option :label="$t('m.KA_Vis_Public')" value="PUBLIC" />
                      </el-select>
                      <el-tag size="small" :type="detail.publishedVersion === selectedVersion ? 'success' : 'info'" effect="plain">
                        {{ detail.publishedVersion ? $t('m.KA_Current_Published', { v: detail.publishedVersion }) : $t('m.KA_Current_Unpublished') }}
                      </el-tag>
                    </div>
                    <div class="knowledge-meta-actions">
                      <a v-if="publicReaderHref" :href="publicReaderHref" target="_blank" rel="noopener noreferrer" class="el-button el-button--default el-button--small">
                        <i class="el-icon-view" /> {{ $t('m.KA_Open_Public_Btn') }}
                      </a>
                      <el-button v-if="!savedReadError && selectedState && !lectureOrigin" size="small" icon="el-icon-reading"
                        :disabled="saving || busy || dirty || conflict || selectedState.state === 'DELETED'"
                        @click="showLectureDraft = true">{{ $t('m.KA_Gen_Lecture_Btn') }}</el-button>
                      <el-button v-if="selectedState && selectedState.state === 'INDEXED' && detail.publishedVersion !== selectedVersion && !dirty" size="small" type="primary"
                        :disabled="busy || saving || conflict"
                        @click="publishVersion">{{ lectureOrigin ? $t('m.KA_Publish_Reviewed_Btn') : $t('m.KA_Publish_Btn') }} v{{ selectedVersion }}</el-button>
                    </div>
                  </div>
                  <div v-if="lectureOrigin" class="knowledge-lecture-origin-strip">
                    <el-tag size="mini" type="info" effect="plain"><i class="el-icon-reading" /> {{ $t('m.KA_Lecture_Origin') }}</el-tag>
                    <span>{{ $t('m.KA_Lecture_Source', { title: lectureOrigin.sourceTitle, v: lectureOrigin.sourceVersion }) }}</span>
                    <span class="knowledge-muted">{{ $t('m.KA_Lecture_Uploader', { name: lectureOrigin.sourceUploaderName || $t('m.KA_Historic_Admin') }) }}</span>
                    <a v-if="safeLectureSourceUrl" :href="safeLectureSourceUrl" target="_blank" rel="noopener noreferrer" class="lecture-origin-link"><i class="el-icon-video-play" /> {{ safeLectureSourceUrl }}</a>
                  </div>
                  <KnowledgeLectureDraft v-if="showLectureDraft" :id="selectedId" :version="selectedVersion"
                    :source-title="form.title" :source-format="form.format"
                    :video-source-url="form.format === 'video' && sourceInfo ? sourceInfo.sourceUrl : null"
                    :source="form.format === 'pdf' ? sourceInfo : null" :identity="identity" @close="showLectureDraft = false" @saved="openLectureDraft" />
                  <p v-if="selectedState && !pdfFile && selectedState.state !== 'INDEXED'" class="knowledge-index-status" role="status"><i :class="['RUNNING', 'QUEUED'].includes(selectedState.jobState) || selectedState.state === 'EXTRACTING' ? 'el-icon-loading' : 'el-icon-document'" /> v{{ selectedVersion }} · {{ stateDescription(selectedState) }}</p>
                  <div v-if="selectedState && (selectedState.state === 'EXTRACTING' || selectedState.jobState === 'RUNNING' && indexProgress)" class="knowledge-ingest-progress">
                    <span v-if="selectedState.state === 'EXTRACTING'"><i class="el-icon-loading" /> {{ $t('m.KA_Stage_Extracting') }}<template v-if="indexProgress && indexProgress.elapsedSeconds != null"> · {{ formatElapsed(indexProgress.elapsedSeconds) }}</template></span>
                    <span v-else>{{ indexProgressText }}</span>
                    <el-progress v-if="indexProgress && indexProgress.total > 0" :percentage="Math.floor(100 * indexProgress.done / indexProgress.total)" />
                  </div>
                  <div v-if="selectedState && selectedState.state === 'PENDING_REVIEW' && !pdfFile" class="knowledge-review-banner">
                    <p>{{ $t('m.KA_Desc_Pending_Review') }}</p>
                    <el-button type="primary" icon="el-icon-check" :loading="busy" :disabled="busy || saving || dirty || conflict" @click="approveIndex">{{ $t('m.KA_Approve_Index_Btn') }}</el-button>
                  </div>
                </template>
                <el-button v-if="savedReadError" type="primary" @click="openDocument(selectedId, selectedVersion)">{{ $t('m.KA_Reload_Saved') }}</el-button>
                <el-form v-else label-position="top" @submit.native.prevent="save">
                  <el-form-item :label="$t('m.KA_Doc_Title_Label')"><el-input v-model="form.title" :maxlength="200" :disabled="saving || busy || conflict" :placeholder="$t('m.KA_Doc_Title_PH')" /></el-form-item>
                  <div v-if="!lectureOrigin" class="knowledge-editor-options">
                    <el-form-item v-if="!selectedId" :label="$t('m.KA_Import_Mode')">
                      <el-radio-group v-model="createMode" size="small" class="knowledge-create-mode" :disabled="saving || busy || fileLoading">
                        <el-radio-button label="upload">{{ $t('m.KA_Mode_Upload') }}</el-radio-button>
                        <el-radio-button label="write">{{ $t('m.KA_Mode_Write') }}</el-radio-button>
                      </el-radio-group>
                    </el-form-item>
                    <el-form-item v-else :label="$t('m.KA_Format_Label')">
                      <span>{{ formatLabel(form.format) }}</span>
                      <el-button v-if="form.format === 'text'" type="text" :disabled="saving || busy || conflict || fileLoading" @click="convertText">{{ $t('m.KA_Convert_Md') }}</el-button>
                    </el-form-item>
                    <el-form-item v-if="!selectedId" :label="$t('m.KA_New_Visibility')"><el-select v-model="form.visibility" :disabled="saving || fileLoading"><el-option :label="$t('m.KA_Vis_Admin')" value="ADMIN" /><el-option :label="$t('m.KA_Vis_Public')" value="PUBLIC" /></el-select></el-form-item>
                    <div v-if="selectedId || createMode === 'upload'"><input ref="file" type="file" accept=".md,.markdown,.txt,.pdf" class="knowledge-file" @change="importFile" /><el-button v-if="selectedId" icon="el-icon-upload2" :disabled="saving || busy || conflict || fileLoading" @click="$refs.file.click()">{{ $t('m.KA_Import_File_Btn') }}</el-button></div>
                  </div>
                  <div
                    v-if="!selectedId && !lectureOrigin && createMode === 'upload' && !pdfFile && !uploadedTextFileName"
                    :class="['knowledge-dropzone', { active: dragActive, disabled: saving || busy || fileLoading }]"
                    role="button"
                    tabindex="0"
                    @click="triggerFilePicker"
                    @keydown.enter.prevent="triggerFilePicker"
                    @dragover.prevent="dragActive = true"
                    @dragleave.prevent="dragActive = false"
                    @drop.prevent="onFileDrop"
                  >
                    <i class="el-icon-upload" aria-hidden="true" />
                    <strong>{{ $t('m.KA_Dropzone_Title') }}</strong>
                    <p>{{ $t('m.KA_Dropzone_Hint') }}</p>
                    <el-button size="small" plain icon="el-icon-upload2" :loading="fileLoading" :disabled="saving || busy || fileLoading" @click.stop="triggerFilePicker">{{ $t('m.KA_Dropzone_Btn') }}</el-button>
                  </div>
                  <div v-if="!pdfFile && uploadedTextFileName && (selectedId || createMode === 'upload')" class="knowledge-source-panel">
                    <div class="pdf-import-heading">
                      <strong><i class="el-icon-document" /> {{ uploadedTextFileName }}</strong>
                      <div class="knowledge-actions">
                        <el-button size="small" plain @click="previewImportedText = !previewImportedText">{{ previewImportedText ? $t('m.KA_Preview_Toggle_Hide') : $t('m.KA_Preview_Toggle_Show') }}</el-button>
                        <el-button v-if="!selectedId" size="small" type="text" :disabled="saving || busy || fileLoading" @click="triggerFilePicker">{{ $t('m.KA_Reselect_File') }}</el-button>
                      </div>
                    </div>
                    <p class="knowledge-muted">{{ $t('m.KA_File_Ready') }} · {{ contentLength.toLocaleString() }} / {{ contentLimit.toLocaleString() }} {{ $t('m.KA_Body_Hint') }}</p>
                  </div>
                  <div v-if="form.format === 'pdf'" class="knowledge-source-panel">
                    <div class="pdf-import-heading">
                      <strong><i class="el-icon-document" /> {{ pdfFile ? pdfFile.name : sourceInfo && sourceInfo.name }}</strong>
                      <div class="knowledge-actions">
                        <el-button v-if="pdfFile && !selectedId" size="small" type="text" :disabled="saving || busy || fileLoading" @click="triggerFilePicker">{{ $t('m.KA_Reselect_File') }}</el-button>
                        <el-button v-if="pdfFile" native-type="submit" type="primary" icon="el-icon-upload2"
                          :loading="saving" :disabled="saving || busy || fileLoading || conflict || !form.title.trim()">
                          {{ saving ? $t('m.KA_Importing') : $t('m.KA_Pdf_Async_Upload_Btn') }}
                        </el-button>
                      </div>
                    </div>
                    <template v-if="pdfFile">
                      <p role="status">{{ pdfTransfer ? (pdfTransfer.percent === 100 ? (form.ocr ? $t('m.KA_Pdf_Uploaded_Ocr') : $t('m.KA_Pdf_Uploaded_Text')) : $t('m.KA_Pdf_Uploading')) : $t('m.KA_Pdf_Selected') }} · {{ (pdfFile.size / 1048576).toFixed(1) }} MiB</p>
                      <div v-if="pdfTransfer" class="pdf-transfer">
                        <el-progress v-if="pdfTransfer.percent < 100" :percentage="pdfTransfer.percent" :stroke-width="8" />
                        <span v-else><i class="el-icon-loading" /> {{ $t('m.KA_Server_Processing') }}</span>
                        <small>{{ $t('m.KA_Pdf_Elapsed', { m: Math.floor(pdfTransfer.seconds / 60), s: pdfTransfer.seconds % 60 }) }}</small>
                      </div>
                      <el-checkbox v-model="form.ocr" :disabled="saving || busy || fileLoading">{{ $t('m.KA_Pdf_Ocr_Check') }}</el-checkbox>
                      <p class="knowledge-muted">{{ form.ocr ? $t('m.KA_Pdf_Ocr_Hint') : $t('m.KA_Pdf_Text_Hint') }}</p>
                      <small>{{ $t('m.KA_Pdf_Limit_Hint') }}</small>
                      <p v-if="error" class="knowledge-error" role="alert">{{ error }}</p>
                    </template>
                    <template v-else-if="sourceInfo">
                      <p v-if="sourceInfo.extracting">{{ $t('m.KA_Desc_Extracting') }}</p>
                      <p v-else>{{ $t('m.KA_Pdf_Pages_Info', { pages: sourceInfo.pages, mode: extractionModeLabel(sourceInfo.extractionMode) }) }}<span v-if="pdfBlankPages.length">{{ $t('m.KA_Pdf_Blank_Pages', { pages: pdfBlankPages.join('、') }) }}</span>。</p>
                      <p v-if="sourceInfo.layout && sourceInfo.layout.outline.length" class="knowledge-muted">{{ $t('m.KA_Pdf_Outline_Info', { count: sourceInfo.layout.outline.length }) }}</p>
                      <div class="knowledge-actions">
                        <el-button size="small" icon="el-icon-refresh" :loading="reextracting" :disabled="busy || saving || dirty || conflict || selectedState && selectedState.state === 'EXTRACTING'" @click="reextractPdf">{{ $t('m.KA_Pdf_Reextract') }}</el-button>
                        <el-button type="text" icon="el-icon-download" :loading="downloading" :disabled="downloading || saving || busy" @click="downloadOriginal">{{ $t('m.KA_Pdf_Download') }}</el-button>
                      </div>
                      <p v-if="reextracting" class="knowledge-muted" role="status">{{ $t('m.KA_Pdf_Reextracting') }}</p>
                    </template>
                  </div>
                  <div v-if="canReviewPdf" class="knowledge-ocr-review">
                    <div class="knowledge-review-toolbar">
                      <div>
                        <h4>{{ $t('m.KA_Pdf_Review_Title') }}</h4>
                        <p class="knowledge-muted">{{ $t('m.KA_Pdf_Review_Hint') }} {{ contentLength.toLocaleString() }} / {{ contentLimit.toLocaleString() }}</p>
                      </div>
                      <el-button size="small" icon="el-icon-magic-stick" :loading="cleaning" :disabled="saving || busy || conflict || fileLoading || cleaning" @click="cleanCurrentContent">{{ $t('m.KA_Clean_Text_Btn') }}</el-button>
                    </div>
                    <div :class="['pdf-review-workspace', {'pdf-review-comparing': pdfPreviewOpen}]">
                      <KnowledgePdfPreview ref="pdfPreview" :key="identity+':'+editorEpoch+':'+selectedId+':'+selectedVersion" :resource="{id:selectedId,version:selectedVersion,maintenance:true}" :identity="identity" :allowed="canMaintain && formOpen && !detailLoading" :pages="sourceInfo.pages" :page="pdfReviewPage" @page-change="selectPdfReviewPage" @open-change="pdfPreviewOpen=$event" />
                      <div>
                        <div class="pdf-review-nav">
                          <el-select v-if="pdfOutlineTopics.length" v-model="pdfOutlineJump" filterable clearable size="small" class="pdf-outline-select" :placeholder="$t('m.KA_Pdf_Outline_Jump_PH')" @change="jumpToOutlinePage">
                            <el-option v-for="(entry, i) in pdfOutlineTopics" :key="'ol-'+i" :value="entry.page" :label="entry.title + ' · ' + $t('m.KA_Pdf_Page_Label', { page: entry.page })">
                              <span :style="{ paddingLeft: Math.max(0, (entry.level - 1) * 10) + 'px' }">{{ entry.title }}</span>
                              <small class="knowledge-muted pdf-outline-page">{{ entry.page }}</small>
                            </el-option>
                          </el-select>
                          <el-checkbox v-if="pdfCollapsedCount > 0" v-model="collapseEmptyPdfPages" size="small">{{ $t('m.KA_Pdf_Collapse_Toggle', { count: pdfCollapsedCount }) }}</el-checkbox>
                        </div>
                        <el-pagination v-if="pdfPages.length > 10" small layout="prev, pager, next" :total="pdfPages.length" :page-size="10" :current-page="Math.floor((pdfReviewPage-1)/10)+1" @current-change="selectPdfReviewPage(($event-1)*10+1)" />
                        <template v-for="(text, index) in pdfPages.slice(pdfReviewStart, pdfReviewStart+10)">
                          <div v-if="isPdfPageCollapsed(pdfReviewStart+index+1, text)" :key="'col-'+(pdfReviewStart+index)" :data-pdf-edit-page="pdfReviewStart+index+1" class="pdf-page-collapsed">
                            <span><strong>{{ $t('m.KA_Pdf_Page_Label', { page: pdfReviewStart+index+1 }) }}</strong> · {{ pdfPageCollapsedLabel(pdfReviewStart+index+1) }}</span>
                            <div class="pdf-page-collapsed-actions">
                              <el-button type="text" size="small" @click="comparePdfPage(pdfReviewStart+index+1)">{{ $t('m.KA_Pdf_Compare_Btn') }}</el-button>
                              <el-button type="text" size="small" @click="toggleExpandPdfPage(pdfReviewStart+index+1)">{{ $t('m.KA_Pdf_Expand_Page') }}</el-button>
                            </div>
                          </div>
                          <el-form-item v-else :key="'ed-'+(pdfReviewStart+index)" :data-pdf-edit-page="pdfReviewStart+index+1" :label="$t('m.KA_Pdf_Page_Label', { page: pdfReviewStart+index+1 })">
                            <el-button type="text" size="small" @click="comparePdfPage(pdfReviewStart+index+1)">{{ $t('m.KA_Pdf_Compare_Btn') }}</el-button>
                            <el-button v-if="isBlankOrTocPage(pdfReviewStart+index+1, text)" type="text" size="small" @click="toggleExpandPdfPage(pdfReviewStart+index+1)">{{ $t('m.KA_Pdf_Collapse_Page') }}</el-button>
                            <small v-if="pdfPageHint(pdfReviewStart+index+1)" class="knowledge-muted pdf-page-hint">{{ pdfPageHint(pdfReviewStart+index+1) }}</small>
                            <el-input :value="text" type="textarea" :rows="5" :disabled="saving || busy || conflict || fileLoading" :maxlength="contentLimit * 2" @input="updatePdfPage(pdfReviewStart+index, $event)" />
                          </el-form-item>
                        </template>
                      </div>
                    </div>
                  </div>
                  <el-form-item v-else-if="form.format !== 'video' && !pdfFile && !(selectedState && selectedState.state === 'EXTRACTING') && (selectedId || createMode === 'write' || previewImportedText)">
                    <div slot="label" class="knowledge-body-label-row">
                      <span>{{ form.format === 'pdf' ? $t('m.KA_Body_Readonly_Label') : $t('m.KA_Body_Label') }}</span>
                      <el-radio-group v-if="form.format === 'markdown'" v-model="markdownViewMode" size="mini" class="knowledge-md-switch">
                        <el-radio-button label="edit">{{ $t('m.KA_Mode_Edit_Md') }}</el-radio-button>
                        <el-radio-button label="preview">{{ $t('m.KA_Mode_Preview_Md') }}</el-radio-button>
                      </el-radio-group>
                      <el-button v-if="form.format !== 'pdf'" size="mini" icon="el-icon-magic-stick" :loading="cleaning" :disabled="saving || busy || conflict || fileLoading || cleaning || generatingCodes || !form.content.trim()" @click="cleanCurrentContent">{{ $t('m.KA_Clean_Text_Btn') }}</el-button>
                      <el-button v-if="selectedId && form.format === 'markdown'" size="mini" type="primary" plain icon="el-icon-document-copy" :loading="generatingCodes" :disabled="saving || busy || dirty || conflict || fileLoading || cleaning || generatingCodes" @click="generateCodeTemplates">{{ $t('m.KA_Gen_Codes_Btn') }}</el-button>
                    </div>
                    <div v-if="form.format === 'markdown' && markdownViewMode === 'preview'" class="knowledge-md-preview">
                      <KnowledgeText :content="form.content" format="markdown" :allow-links="!lectureOrigin" :video-jump-base-url="safeLectureSourceUrl" />
                    </div>
                    <el-input v-else v-model="form.content" type="textarea" :rows="14" :readonly="form.format === 'pdf'" :disabled="saving || busy || conflict || fileLoading" :maxlength="contentLimit * 2" :placeholder="pdfFile ? $t('m.KA_Body_Pdf_PH') : $t('m.KA_Body_Text_PH')" />
                    <small class="knowledge-muted">{{ contentLength.toLocaleString() }} / {{ contentLimit.toLocaleString() }} {{ $t('m.KA_Body_Hint') }}</small>
                  </el-form-item>
                  <template v-if="form.format === 'video' && sourceInfo">
                    <div class="knowledge-actions video-saved-toolbar">
                      <el-button size="small" icon="el-icon-magic-stick" :loading="cleaning" :disabled="saving || busy || conflict || cleaning || proofreading || !form.content" @click="cleanCurrentContent">{{ $t('m.KV_Clean_Btn') }}</el-button>
                      <el-button size="small" type="primary" plain icon="el-icon-cpu" :loading="proofreading" :disabled="saving || busy || conflict || cleaning || proofreading || !form.content" @click="proofreadCurrentVideo">{{ $t('m.KV_Proofread_Btn') }}</el-button>
                    </div>
                    <KnowledgeVideo :key="identity+':'+selectedId+':'+selectedVersion" :resource="{ id: selectedId, version: selectedVersion, maintenance: true }" :content="form.content" :source="sourceInfo" :editable="!saving && !busy && !conflict && !proofreading" :allowed="canMaintain" @input="form.content=$event;form.reviewedVideo=true;error=''" />
                  </template>
                  <div v-if="!pdfFile && !(selectedState && selectedState.state === 'EXTRACTING') && (selectedId || createMode === 'write' || uploadedTextFileName)" class="knowledge-save-block">
                    <el-checkbox v-model="form.reviewFirst" :disabled="saving || busy || conflict || fileLoading">{{ $t('m.KA_Review_First_Check') }}</el-checkbox>
                    <div class="knowledge-actions knowledge-editor-save">
                      <el-button native-type="submit" type="primary" :loading="saving" :disabled="saving || busy || fileLoading || conflict || !form.title.trim() || !hasBody || selectedId && !dirty">{{ saveButtonLabel }}</el-button>
                      <small v-if="dirty" class="knowledge-muted">{{ $t('m.KA_Unsaved_Tag') }}</small>
                    </div>
                  </div>
                </el-form>
                <div v-if="detail" class="knowledge-publication"><h3>{{ $t('m.KA_Publish_Section') }}</h3><p class="knowledge-muted">{{ $t('m.KA_Publish_Hint') }}</p><div class="knowledge-actions"><el-button type="primary" :disabled="busy || saving || dirty || conflict || !selectedState || selectedState.state !== 'INDEXED' || detail.publishedVersion === selectedVersion" @click="publishVersion">{{ lectureOrigin ? $t('m.KA_Publish_Reviewed_Btn') : $t('m.KA_Publish_Btn') }} v{{ selectedVersion }}</el-button><el-button :disabled="busy || saving || dirty || conflict || !detail.publishedVersion" @click="command('unpublish', {}, $t('m.KA_Unpublish_Confirm'))">{{ $t('m.KA_Unpublish_Btn') }}</el-button><el-button :disabled="busy || saving || dirty || conflict || !selectedState || selectedState.state === 'PENDING_REVIEW' || selectedState.jobState === 'RUNNING' || selectedState.jobState === 'QUEUED'" @click="command('versions/'+selectedVersion+'/retry', {}, $t('m.KA_Retry_Confirm'))">{{ selectedState && selectedState.state === 'INDEXED' ? $t('m.KA_Rebuild_Index') : $t('m.KA_Retry_Ingest') }}</el-button><el-button type="text" class="knowledge-delete" :disabled="busy || saving || dirty || conflict" @click="command('delete', {}, $t('m.KA_Delete_Confirm'))">{{ $t('m.KA_Delete_Doc') }}</el-button></div>
                  <div v-if="learningLessonOptions.length" class="knowledge-attach-panel">
                    <h4>{{ $t('m.KA_Attach_Title') }}</h4>
                    <p v-if="mountedLessons.length" class="knowledge-muted">{{ $t('m.KA_Attach_Current') }}{{ mountedLessons.join('、') }}</p>
                    <div class="knowledge-attach-controls">
                      <el-select v-model="selectedLessonId" filterable clearable size="small" :placeholder="$t('m.KA_Attach_PH')" :disabled="attachingLesson || busy || saving">
                        <el-option v-for="opt in learningLessonOptions" :key="opt.id" :value="opt.id" :label="opt.label" />
                      </el-select>
                      <el-checkbox v-model="publishOnAttach" :disabled="attachingLesson || busy || saving || !selectedState || selectedState.state !== 'INDEXED'">{{ $t('m.KA_Attach_Publish_Check') }}</el-checkbox>
                      <el-button size="small" type="primary" plain :loading="attachingLesson" :disabled="!selectedLessonId || attachingLesson || busy || saving || dirty || conflict" @click="attachToLearningPath">{{ $t('m.KA_Attach_Btn') }}</el-button>
                    </div>
                    <p v-if="attachError" class="knowledge-error" role="alert">{{ attachError }}</p>
                  </div>
                </div>
              </template>
            </section>
          </div>
        </el-tab-pane>
        <el-tab-pane v-if="videoConfigured" :label="$t('m.KA_Tab_Videos')" name="videos">
          <KnowledgeVideoImports :embedded="true" :initial-task-id="selectedVideoTaskId" :key="identity+':'+(selectedId || 'new')" :target-id="selectedId" :expected-revision="loadedRevision" :title="form.title" :scope="detail && form.format === 'video' ? detail.visibility : 'ADMIN'" @close="activeTab='documents'" @saved="onVideoSaved" @open="openFromVideoSaved($event)" />
        </el-tab-pane>
        <el-tab-pane name="review">
          <span slot="label">{{ $t('m.KA_Tab_Review') }} <el-badge v-if="reviewBadgeCount > 0" :value="reviewBadgeCount" class="knowledge-tab-badge" /></span>
          <section class="knowledge-surface knowledge-review-queue">
            <div class="knowledge-editor-heading">
              <div>
                <h3>{{ $t('m.KA_Review_Queue_Title') }}</h3>
                <p class="knowledge-muted">{{ $t('m.KA_Review_Queue_Desc') }}</p>
              </div>
              <el-button icon="el-icon-refresh" size="small" :loading="reviewLoading" @click="loadReviewQueue">{{ $t('m.KA_Refresh_List') }}</el-button>
            </div>
            <p v-if="reviewError" class="knowledge-error" role="alert">{{ reviewError }}</p>
            <div v-if="!reviewQueue.pendingDocuments.length && !reviewReadyVideos.length && !reviewQueue.processingDocuments.length && !reviewActiveVideos.length" class="knowledge-empty">
              <i class="el-icon-circle-check" />
              <h3>{{ $t('m.KA_Review_Empty') }}</h3>
            </div>
            <template v-else>
              <div v-if="reviewQueue.pendingDocuments.length" class="review-group">
                <h4>{{ $t('m.KA_Review_Pending_Docs') }} ({{ reviewQueue.pendingDocuments.length }})</h4>
                <div class="review-card-list">
                  <article v-for="item in reviewQueue.pendingDocuments" :key="'pd-'+item.id+'-'+item.version" class="review-card">
                    <div class="review-card-main">
                      <strong>{{ item.title }}</strong>
                      <div class="review-card-meta">
                        <el-tag size="mini">{{ formatLabel(item.format) }}</el-tag>
                        <el-tag size="mini" type="warning">{{ $t('m.KA_Review_Version', { v: item.version }) }} · {{ $t('m.KA_State_Pending_Review') }}</el-tag>
                        <span>{{ item.visibility === 'PUBLIC' ? $t('m.KA_Vis_Public') : $t('m.KA_Vis_Admin') }}</span>
                        <span v-if="item.createdByName">{{ $t('m.KA_Review_Uploader', { name: item.createdByName }) }}</span>
                      </div>
                    </div>
                    <el-button type="primary" size="small" @click="openFromReview(item.id, item.version)">{{ $t('m.KA_Review_Go_Doc') }}</el-button>
                  </article>
                </div>
              </div>
              <div v-if="reviewReadyVideos.length" class="review-group">
                <h4>{{ $t('m.KA_Review_Pending_Videos') }} ({{ reviewReadyVideos.length }})</h4>
                <div class="review-card-list">
                  <article v-for="task in reviewReadyVideos" :key="'rv-'+task.id" class="review-card">
                    <div class="review-card-main">
                      <strong>{{ task.title }}</strong>
                      <div class="review-card-meta">
                        <el-tag size="mini">{{ $t('m.KA_Fmt_Video') }}</el-tag>
                        <el-tag size="mini" type="success">{{ $t('m.KV_State_Ready') }}</el-tag>
                        <span>{{ task.sourceName }}</span>
                      </div>
                    </div>
                    <el-button type="primary" size="small" @click="openVideoFromReview(task.id)">{{ $t('m.KA_Review_Go_Video') }}</el-button>
                  </article>
                </div>
              </div>
              <div v-if="reviewQueue.processingDocuments.length || reviewActiveVideos.length" class="review-group">
                <h4>{{ $t('m.KA_Review_Background_Tasks') }} ({{ reviewQueue.processingDocuments.length + reviewActiveVideos.length }})</h4>
                <div class="review-card-list">
                  <article v-for="item in reviewQueue.processingDocuments" :key="'bgd-'+item.id+'-'+item.version" class="review-card">
                    <div class="review-card-main">
                      <strong>{{ item.title }}</strong>
                      <div class="review-card-meta">
                        <el-tag size="mini">{{ formatLabel(item.format) }}</el-tag>
                        <el-tag size="mini" :type="item.versionState === 'FAILED' || item.jobState === 'FAILED' ? 'danger' : 'info'">{{ docBgStatusLabel(item) }}</el-tag>
                        <span>{{ $t('m.KA_Review_Version', { v: item.version }) }}</span>
                        <span v-if="item.createdByName">{{ $t('m.KA_Review_Uploader', { name: item.createdByName }) }}</span>
                      </div>
                    </div>
                    <el-button size="small" @click="openFromReview(item.id, item.version)">{{ $t('m.KA_Review_View_Progress') }}</el-button>
                  </article>
                  <article v-for="task in reviewActiveVideos" :key="'bgv-'+task.id" class="review-card">
                    <div class="review-card-main">
                      <strong>{{ task.title }}</strong>
                      <div class="review-card-meta">
                        <el-tag size="mini">{{ $t('m.KA_Fmt_Video') }}</el-tag>
                        <el-tag size="mini" :type="task.state === 'FAILED' ? 'danger' : 'info'">{{ videoBgStatusLabel(task) }}</el-tag>
                        <span>{{ task.sourceName }}</span>
                      </div>
                      <el-progress v-if="task.durationMs && ['QUEUED','RUNNING'].includes(task.state)" :percentage="Math.floor((task.processedMs || 0) / task.durationMs * 100)" :stroke-width="6" class="review-mini-progress" />
                    </div>
                    <el-button size="small" @click="openVideoFromReview(task.id)">{{ $t('m.KA_Review_View_Progress') }}</el-button>
                  </article>
                </div>
              </div>
            </template>
          </section>
        </el-tab-pane>
      </el-tabs>
    </template>
  </section>
</template>
<script>
import api from '@/common/api';
import { pollKnowledgeAsyncJob } from '@/common/knowledgeApi';
import authoringGuard, { confirmAuthoringDiscard } from '@/common/authoringGuard';
import { requestId, responseData, errorMessage } from '@/common/objective';
import { pdfLimits, knowledgePdfBlob, saveKnowledgePdf } from '@/common/knowledgeDownload';
import { videoTranscript } from '@/common/knowledgeVideo';
import { plainTextToMarkdown, safeVideoBaseUrl } from '@/common/knowledgeMarkdown';
import KnowledgeLectureDraft from '@/components/admin/KnowledgeLectureDraft';
import KnowledgeText from '@/components/oj/learning/KnowledgeText';
import KnowledgeVideo from '@/components/oj/learning/KnowledgeVideo';
import KnowledgePdfPreview from '@/components/oj/learning/KnowledgePdfPreview';
import KnowledgeVideoImports from '@/components/admin/KnowledgeVideoImports';
import '@/styles/knowledge.css';
const empty = () => ({ title: '', content: '', format: 'markdown', visibility: 'ADMIN', ocr: false, reviewedOcr: false, reviewedPdf: false, reviewFirst: true });
export default {
  name: 'KnowledgeAdmin', mixins: [authoringGuard], components: { KnowledgeLectureDraft, KnowledgeText, KnowledgeVideo, KnowledgePdfPreview, KnowledgeVideoImports },
  data: () => ({ activeTab: 'documents', createMode: 'upload', markdownViewMode: 'edit', uploadedTextFileName: '', previewImportedText: false, dragActive: false, reextracting: false, cleaning: false, proofreading: false, generatingCodes: false, learningStages: [], selectedLessonId: '', publishOnAttach: true, attachingLesson: false, attachError: '', collapseEmptyPdfPages: true, expandedPdfPages: {}, pdfOutlineJump: null, indexProgress: null, indexProgressLoading: false, showLectureDraft: false, lectureOrigin: null, pdfReviewPage: 1, pdfPreviewOpen: false, videoConfigured: false, items: [], total: 0, page: 1, keyword: '', listLoading: false, listError: '', indexConfigured: null, listRequest: 0, detailRequest: 0, selectedId: null, selectedVersion: null, detail: null, loadedRevision: null, detailLoading: false, formOpen: false, form: empty(), nonce: '', saving: false, busy: false, fileLoading: false, error: '', editorEpoch: 0, pdfFile: null, pdfTransfer: null, savedReadError: false, attachmentId: '', sourceInfo: null, downloading: false, reviewQueue: { pendingDocuments: [], processingDocuments: [], pendingCount: 0 }, reviewVideoTasks: [], reviewLoading: false, reviewError: '', selectedVideoTaskId: null }),
  computed: {
    identity() { return [this.$store.getters.userInfo.uid, this.$store.getters.authEpoch, (this.$store.getters.userInfo.roleList || []).slice().sort().join(',')].join(':'); },
    canMaintain() { return (this.$store.getters.userInfo.roleList || []).some(role => role === 'root' || role === 'admin'); },
    authoringState() { return this.formOpen && !this.detailLoading ? { ...this.form, attachmentId: this.attachmentId } : null; },
    authoringDiscardMessage() { if (this.pdfFile) return '这个 PDF 还未保存。继续编辑后，点击文件旁的“上传并后台提取”即可导入。放弃修改将清除本次选择。'; return '尚未保存的资料内容将丢失，已保存的版本会保留。是否放弃本次编辑？'; },
    dirty() { return this.hasUnsavedAuthoring(); },
    conflict() { return this.detail && this.detail.revision !== this.loadedRevision; },
    selectedState() { return this.detail && this.detail.versions.find(version => version.version === this.selectedVersion); },
    reviewReadyVideos() { return this.reviewVideoTasks.filter(task => task.state === 'READY'); },
    reviewActiveVideos() { return this.reviewVideoTasks.filter(task => ['QUEUED', 'RUNNING', 'FAILED'].includes(task.state)); },
    reviewBadgeCount() { return (this.reviewQueue.pendingCount || 0) + this.reviewReadyVideos.length; },
    saveButtonLabel() {
      if (this.form.reviewFirst) return this.$t('m.KA_Save_Draft_Btn');
      return this.selectedId ? this.$t('m.KA_Save_New_Ver') : this.$t('m.KA_Save_Doc');
    },
    pdfBlankPages() {
      const toc = this.sourceInfo && this.sourceInfo.layout ? this.sourceInfo.layout.tocPages : [];
      return this.sourceInfo && this.sourceInfo.emptyPages ? this.sourceInfo.emptyPages.filter(page => !toc.includes(page)) : [];
    },
    indexProgressText() {
      const progress = this.indexProgress;
      if (!progress) return '';
      const stage = {
        WAITING: this.$t('m.KA_Stage_Waiting'),
        STARTING: this.$t('m.KA_Stage_Starting'),
        CHUNKING: this.$t('m.KA_Stage_Chunking'),
        EMBEDDING: this.$t('m.KA_Stage_Embedding'),
        CONTEXT: this.$t('m.KA_Stage_Context'),
        WRITING: this.$t('m.KA_Stage_Writing'),
        EXTRACTING: this.$t('m.KA_Stage_Extracting'),
      };
      const elapsed = progress.elapsedSeconds || 0;
      return (stage[progress.stage] || this.$t('m.KA_Stage_Running')) +
        (progress.total > 0 ? this.$t('m.KA_Progress_Segs', { done: progress.done, total: progress.total }) : '') +
        this.$t('m.KA_Progress_Elapsed') + this.formatElapsed(elapsed);
    },
    contentLength() { return Array.from(this.form.content).length; },
    contentLimit() { return this.form.format === 'pdf' ? pdfLimits.characters : 200000; },
    canReviewPdf() { return this.form.format === 'pdf' && !this.pdfFile && this.sourceInfo && !this.sourceInfo.extracting && ['NATIVE', 'NATIVE_REVIEWED', 'OCR', 'OCR_REVIEWED'].includes(this.sourceInfo.extractionMode); },
    pdfReviewStart() { return Math.floor((this.pdfReviewPage - 1) / 10) * 10; },
    pdfPages() { return this.canReviewPdf ? this.form.content.split('\n\f\n') : []; },
    pdfOutlineTopics() { return this.sourceInfo && this.sourceInfo.layout && this.sourceInfo.layout.outline || []; },
    pdfCollapsedCount() { return this.pdfPages.reduce((sum, text, idx) => sum + (this.isBlankOrTocPage(idx + 1, text) ? 1 : 0), 0); },
    hasBody() { return ['pdf', 'video'].includes(this.form.format) ? !!(this.pdfFile || this.sourceInfo && this.form.sourceVersion) : !!this.form.content.trim(); },
    safeLectureSourceUrl() { return safeVideoBaseUrl(this.lectureOrigin && this.lectureOrigin.sourceUrl); },
    publicReaderHref() {
      if (!this.detail || !this.detail.publishedVersion || !this.selectedId) return null;
      return this.$router.resolve({
        name: 'KnowledgeDocument',
        params: { documentID: this.selectedId },
        query: { version: this.detail.publishedVersion },
      }).href;
    },
    learningLessonOptions() {
      const options = [];
      for (const stage of this.learningStages || []) {
        for (const lesson of stage.lessons || []) {
          options.push({ id: lesson.id, label: stage.title + ' · ' + lesson.title });
        }
      }
      return options;
    },
    mountedLessons() {
      if (!this.selectedId) return [];
      const matched = [];
      for (const stage of this.learningStages || []) {
        for (const lesson of stage.lessons || []) {
          if ((lesson.materials || []).some(item => item && item.documentId === this.selectedId)) {
            matched.push(stage.title + ' · ' + lesson.title);
          }
        }
      }
      return matched;
    },
  },
  watch: {
    identity() { this.activeTab = 'documents'; this.videoConfigured = false; this.selectedVideoTaskId = null; this.reviewQueue = { pendingDocuments: [], processingDocuments: [], pendingCount: 0 }; this.reviewVideoTasks = []; this.resetEditor(); this.items = []; this.total = 0; this.listRequest++; this.listLoading = false; this.listError = ''; if (this.canMaintain) this.loadList(); },
    videoConfigured(val) { if (!val && this.activeTab === 'videos') this.activeTab = 'documents'; },
    createMode(val) {
      if (val === 'write') {
        this.dragActive = false;
        this.uploadedTextFileName = '';
        this.previewImportedText = false;
        if (this.pdfFile) {
          this.pdfFile = null;
          this.attachmentId = '';
          this.form = { ...this.form, format: 'markdown', ocr: false, reviewedOcr: false, reviewedPdf: false };
        }
      }
    },
  },
  mounted() { if (this.canMaintain) { this.loadList(); this.loadLearningPath(); } this.poll = setInterval(() => { if (!document.hidden && this.canMaintain && !this.saving && !this.busy && !this.detailLoading) { if (this.selectedId) this.refreshDetail(); this.loadReviewQueue(); } }, 5000); },
  beforeDestroy() { this.clearPdfTransfer(); this.editorEpoch++; this.listRequest++; this.detailRequest++; clearInterval(this.poll); },
  methods: {
    formatElapsed(elapsed) {
      return (elapsed >= 60 ? Math.floor(elapsed / 60) + this.$t('m.KA_Min') + ' ' : '') + (elapsed % 60) + this.$t('m.KA_Sec');
    },
    docBgStatusLabel(item) {
      if (item.versionState === 'FAILED' || item.jobState === 'FAILED') return this.$t('m.KA_Job_Failed');
      if (item.versionState === 'EXTRACTING') return this.$t('m.KA_Job_Extracting');
      if (item.jobState === 'RUNNING') return this.$t('m.KA_Job_Indexing');
      return this.$t('m.KA_Job_Queued');
    },
    videoBgStatusLabel(task) {
      if (task.state === 'FAILED') return this.$t('m.KA_Job_Failed');
      if (task.stage === 'DOWNLOAD') return this.$t('m.KA_Job_Downloading');
      if (task.state === 'RUNNING') return this.$t('m.KA_Job_Transcribing');
      return this.$t('m.KA_Job_Queued');
    },
    formatLabel(format) {
      return {
        markdown: this.$t('m.KA_Fmt_Markdown'),
        text: this.$t('m.KA_Fmt_Text'),
        pdf: this.$t('m.KA_Fmt_Pdf'),
        video: this.$t('m.KA_Fmt_Video'),
      }[format] || format;
    },
    extractionModeLabel(mode) {
      if (mode === 'OCR_REVIEWED') return this.$t('m.KA_Pdf_Mode_Ocr_Rev');
      if (mode === 'OCR') return this.$t('m.KA_Pdf_Mode_Ocr');
      if (mode === 'NATIVE_REVIEWED') return this.$t('m.KA_Pdf_Mode_Nat_Rev');
      return this.$t('m.KA_Pdf_Mode_Nat');
    },
    pdfPageHint(page) {
      const layout = this.sourceInfo && this.sourceInfo.layout;
      if (!layout) return '';
      if (layout.tocPages.includes(page)) return this.$t('m.KA_Toc_Hint');
      return layout.visualPages.includes(page) ? this.$t('m.KA_Visual_Hint') : '';
    },
    isTocPdfPage(page) {
      const layout = this.sourceInfo && this.sourceInfo.layout;
      return !!(layout && Array.isArray(layout.tocPages) && layout.tocPages.includes(page));
    },
    isBlankOrTocPage(page, text) {
      return !(text && text.trim()) || this.isTocPdfPage(page);
    },
    isPdfPageCollapsed(page, text) {
      return this.collapseEmptyPdfPages && !this.expandedPdfPages[page] && this.isBlankOrTocPage(page, text);
    },
    pdfPageCollapsedLabel(page) {
      return this.isTocPdfPage(page) ? this.$t('m.KA_Pdf_Collapsed_Toc') : this.$t('m.KA_Pdf_Collapsed_Blank');
    },
    toggleExpandPdfPage(page) {
      this.$set(this.expandedPdfPages, page, !this.expandedPdfPages[page]);
    },
    jumpToOutlinePage(page) {
      if (Number.isInteger(page)) this.selectPdfReviewPage(page);
    },
    comparePdfPage(page) { this.selectPdfReviewPage(page); if (this.$refs.pdfPreview) this.$refs.pdfPreview.open(); },
    selectPdfReviewPage(page) { if (!Number.isInteger(page) || page < 1 || page > this.pdfPages.length) return; this.pdfReviewPage = page; this.$nextTick(() => { const target = this.$el.querySelector('[data-pdf-edit-page="'+page+'"]'); if (target) target.scrollIntoView({block:'nearest'}); }); },
    updatePdfPage(index, text) { if (!this.canReviewPdf || !this.canMaintain || this.saving || this.busy || this.conflict) return; if (text.includes('\f')) { this.error = '单页校订不能包含换页符。'; return; } const pages = this.pdfPages.slice(); pages[index] = text; this.form.content = pages.join('\n\f\n'); this.form.reviewedPdf = true; this.error = ''; },
    current(identity, epoch) { return this.canMaintain && identity === this.identity && (epoch == null || epoch === this.editorEpoch); },
    resetEditor() { this.clearPdfTransfer(); this.createMode = 'upload'; this.markdownViewMode = 'edit'; this.uploadedTextFileName = ''; this.previewImportedText = false; this.dragActive = false; this.reextracting = false; this.cleaning = false; this.proofreading = false; this.generatingCodes = false; this.selectedLessonId = ''; this.attachingLesson = false; this.attachError = ''; this.collapseEmptyPdfPages = true; this.expandedPdfPages = {}; this.pdfOutlineJump = null; this.indexProgress = null; this.indexProgressLoading = false; this.savedReadError = false; this.showLectureDraft = false; this.lectureOrigin = null; this.pdfReviewPage = 1; this.pdfPreviewOpen = false; this.editorEpoch++; this.detailRequest++; this.formOpen = false; this.selectedId = null; this.selectedVersion = null; this.detail = null; this.loadedRevision = null; this.detailLoading = false; this.form = empty(); this.nonce = ''; this.saving = false; this.busy = false; this.fileLoading = false; this.error = ''; this.pdfFile = null; this.attachmentId = ''; this.sourceInfo = null; this.downloading = false; this.markAuthoringClean(); },
    async loadLearningPath() {
      if (!this.canMaintain) return;
      try {
        const data = responseData(await api.adminGetLearningPath());
        this.learningStages = Array.isArray(data.stages) ? data.stages : [];
      } catch (_) {
        this.learningStages = [];
      }
    },
    async generateCodeTemplates() {
      if (this.saving || this.busy || this.dirty || this.conflict || this.generatingCodes || !this.selectedId || this.form.format !== 'markdown') return;
      const identity = this.identity, epoch = this.editorEpoch;
      this.generatingCodes = true; this.error = '';
      try {
        const model = responseData(await api.aiSettings());
        if (!this.current(identity, epoch)) return;
        if (model && model.contestBlocked) {
          this.$message.warning(this.$t('m.KV_Proofread_Contest_Blocked'));
          return;
        }
        if (!model || !model.configured || !model.fingerprint) {
          this.$message.info(this.$t('m.KV_Proofread_No_Model'));
          return;
        }
        try {
          await this.$confirm(this.$t('m.KA_Gen_Codes_Confirm', { model: model.model }), this.$t('m.KA_Gen_Codes_Btn'), {
            confirmButtonText: this.$t('m.KA_Confirm_Continue'),
            cancelButtonText: this.$t('m.KA_Cancel'),
            type: 'info',
          });
        } catch (_) {
          return;
        }
        if (!this.current(identity, epoch)) return;
        const submitted = responseData(await api.knowledgeLectureCodeTemplates(this.selectedId, this.selectedVersion, {
          requestId: requestId(),
          languages: ['cpp', 'python', 'java'],
          allowModelExcerpts: true,
          modelFingerprint: model.fingerprint,
        }));
        if (!this.current(identity, epoch)) return;
        const data = submitted && submitted.jobId
          ? await pollKnowledgeAsyncJob(submitted.jobId, {
            isCancelled: () => !this.current(identity, epoch),
          })
          : submitted;
        if (!data || !this.current(identity, epoch)) return;
        this.form = { ...this.form, content: data.content };
        this.$message.success(this.$t('m.KA_Gen_Codes_Done'));
      } catch (error) {
        if (this.current(identity, epoch)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, epoch)) this.generatingCodes = false;
      }
    },
    async attachToLearningPath() {
      if (!this.selectedId || !this.selectedLessonId || this.attachingLesson || this.busy || this.saving || this.dirty || this.conflict) return;
      const identity = this.identity, epoch = this.editorEpoch;
      this.attachingLesson = true; this.attachError = '';
      try {
        if (this.publishOnAttach && this.selectedState && this.selectedState.state === 'INDEXED') {
          if (this.detail && this.detail.visibility !== 'PUBLIC') {
            const visData = responseData(await api.knowledgeChange(this.selectedId, 'visibility', {
              expectedRevision: this.loadedRevision,
              visibility: 'PUBLIC',
            }));
            if (!this.current(identity, epoch)) return;
            this.detail = visData; this.loadedRevision = visData.revision; this.form.visibility = visData.visibility;
          }
          if (this.detail && this.detail.publishedVersion !== this.selectedVersion) {
            const pubData = responseData(await api.knowledgeChange(this.selectedId, 'publish', {
              expectedRevision: this.loadedRevision,
              version: this.selectedVersion,
              ...(this.lectureOrigin ? { reviewedLecture: true } : {}),
            }));
            if (!this.current(identity, epoch)) return;
            this.detail = pubData; this.loadedRevision = pubData.revision;
          }
        }
        const res = responseData(await api.adminAttachLearningMaterial({
          lessonId: this.selectedLessonId,
          documentId: this.selectedId,
          heading: this.form.title || '',
        }));
        if (!this.current(identity, epoch)) return;
        this.learningStages = Array.isArray(res.stages) ? res.stages : this.learningStages;
        this.$message.success(res.alreadyAttached
          ? this.$t('m.KA_Attach_Exists', { target: res.stageTitle + ' · ' + res.lessonTitle })
          : this.$t('m.KA_Attach_Done', { target: res.stageTitle + ' · ' + res.lessonTitle }));
        this.markAuthoringClean();
        this.loadList();
      } catch (error) {
        if (this.current(identity, epoch)) this.attachError = errorMessage(error);
      } finally {
        if (this.current(identity, epoch)) this.attachingLesson = false;
      }
    },
    async loadList() { if (!this.canMaintain) return; const identity = this.identity, request = ++this.listRequest; this.listLoading = true; this.listError = ''; try { const data = responseData(await api.knowledgeAdminList({ page: this.page, keyword: this.keyword })); if (!this.current(identity) || request !== this.listRequest) return; this.items = data.items; this.total = data.total; this.indexConfigured = data.indexConfigured; this.videoConfigured = data.videoConfigured === true; this.loadReviewQueue(); } catch (error) { if (this.current(identity) && request === this.listRequest) this.listError = errorMessage(error); } finally { if (this.current(identity) && request === this.listRequest) this.listLoading = false; } },
    async loadReviewQueue() {
      if (!this.canMaintain || this.reviewLoading) return;
      const identity = this.identity;
      this.reviewLoading = true;
      this.reviewError = '';
      try {
        const queueData = responseData(await api.knowledgeReviewQueue());
        if (!this.current(identity)) return;
        this.reviewQueue = queueData;
        if (this.videoConfigured) {
          const videoData = responseData(await api.knowledgeVideoImports());
          if (this.current(identity)) this.reviewVideoTasks = videoData.items || [];
        }
      } catch (error) {
        if (this.current(identity)) this.reviewError = errorMessage(error);
      } finally {
        if (this.current(identity)) this.reviewLoading = false;
      }
    },
    async openFromReview(id, version) {
      this.activeTab = 'documents';
      await this.openDocument(id, version);
    },
    openVideoFromReview(taskId) {
      this.selectedVideoTaskId = taskId;
      this.activeTab = 'videos';
    },
    onVideoSaved() {
      this.loadList();
    },
    openFromVideoSaved(event) {
      this.activeTab = 'documents';
      this.openDocument(event.id, event.version);
    },
    async createNewFromHeader() { this.activeTab = 'documents'; await this.newDocument(); },
    async newDocument() { const identity = this.identity; if (!await confirmAuthoringDiscard(this) || !this.current(identity)) return; this.resetEditor(); this.formOpen = true; this.nonce = requestId(); this.markAuthoringClean(); },
    async closeEditor() { const identity = this.identity; if (await confirmAuthoringDiscard(this) && this.current(identity)) this.resetEditor(); },
    async openDocument(id, version) { const identity = this.identity; if (!await confirmAuthoringDiscard(this) || !this.current(identity)) return; this.resetEditor(); this.selectedId = id; this.formOpen = true; this.detailLoading = true; const epoch = this.editorEpoch, request = ++this.detailRequest; try { const data = responseData(await api.knowledgeAdminDetail(id)); if (!this.current(identity, epoch) || request !== this.detailRequest) return; this.detail = data; this.loadedRevision = data.revision; this.indexConfigured = data.indexConfigured; await this.loadVersion(version || data.latestVersion, identity, epoch); } catch (error) { if (this.current(identity, epoch)) this.error = errorMessage(error); } finally { if (this.current(identity, epoch)) this.detailLoading = false; this.$nextTick(() => { if (this.current(identity, epoch)) this.markAuthoringClean(); }); } },
    async loadVersion(version, identity, epoch) { this.markdownViewMode = 'edit'; this.indexProgress = null; this.indexProgressLoading = false; this.pdfReviewPage = 1; this.pdfPreviewOpen = false; this.collapseEmptyPdfPages = true; this.expandedPdfPages = {}; this.pdfOutlineJump = null; const data = responseData(await api.knowledgeAdminVersion(this.selectedId, version)); if (!this.current(identity, epoch)) return; this.selectedVersion = version; this.form = { title: data.title, format: data.format, content: data.content, visibility: this.detail.visibility, ocr: !!(data.source && ['OCR', 'OCR_REVIEWED'].includes(data.source.extractionMode)), reviewedOcr: false, reviewedPdf: false, reviewedVideo: false, reviewFirst: data.state === 'PENDING_REVIEW', ...(['pdf', 'video'].includes(data.format) ? { sourceVersion: version } : {}) }; this.pdfFile = null; this.attachmentId = ''; this.sourceInfo = data.source || null; this.lectureOrigin = data.lecture || null; this.nonce = requestId(); this.error = ''; this.refreshIndexProgress(); },
    async selectVersion(version) { const identity = this.identity; if (!await confirmAuthoringDiscard(this) || !this.current(identity)) return; this.editorEpoch++; const epoch = this.editorEpoch; this.detailRequest++; this.detailLoading = true; try { await this.loadVersion(version, identity, epoch); } catch (error) { if (this.current(identity, epoch)) this.error = errorMessage(error); } finally { if (this.current(identity, epoch)) { this.detailLoading = false; this.markAuthoringClean(); } } },
    async refreshDetail() {
      const identity = this.identity, epoch = this.editorEpoch, id = this.selectedId, request = ++this.detailRequest;
      const wasExtracting = this.selectedState && this.selectedState.state === 'EXTRACTING';
      try {
        const data = responseData(await api.knowledgeAdminDetail(id));
        if (this.current(identity, epoch) && request === this.detailRequest) {
          this.detail = data; this.indexConfigured = data.indexConfigured;
          const nowState = this.selectedState && this.selectedState.state;
          if (wasExtracting && nowState && nowState !== 'EXTRACTING' && !this.dirty) {
            this.loadedRevision = data.revision;
            await this.loadVersion(this.selectedVersion, identity, epoch);
            this.$nextTick(() => { if (this.current(identity, epoch)) this.markAuthoringClean(); });
            this.loadList();
          } else {
            this.refreshIndexProgress();
          }
        }
      } catch (error) {
        if (this.current(identity, epoch) && request === this.detailRequest) this.error = errorMessage(error);
      }
    },
    async refreshIndexProgress() {
      if (this.indexProgressLoading || !this.selectedState || (this.selectedState.jobState !== 'RUNNING' && this.selectedState.state !== 'EXTRACTING')) return;
      const identity = this.identity, epoch = this.editorEpoch, version = this.selectedVersion;
      this.indexProgressLoading = true;
      try {
        const progress = responseData(await api.knowledgeIndexProgress(this.selectedId, version));
        if (this.current(identity, epoch) && this.selectedVersion === version) this.indexProgress = progress;
      } catch (_) {
        if (this.current(identity, epoch) && this.selectedVersion === version) this.indexProgress = null;
      } finally {
        if (this.current(identity, epoch) && this.selectedVersion === version) this.indexProgressLoading = false;
      }
    },
    stateLabel(version) {
      if (version.state === 'EXTRACTING') return this.$t('m.KA_State_Extracting');
      if (version.state === 'PENDING_REVIEW') return this.$t('m.KA_State_Pending_Review');
      if (version.jobState === 'RUNNING') return this.$t('m.KA_Stage_Running');
      if (version.jobState === 'QUEUED') return version.attempts ? this.$t('m.KA_State_Queued_Retry') : this.$t('m.KA_State_Queued');
      return { INDEXED: this.$t('m.KA_State_Indexed'), FAILED: this.$t('m.KA_State_Failed'), DELETED: this.$t('m.KA_State_Deleted'), QUEUED: this.$t('m.KA_State_Queued') }[version.state] || version.state;
    },
    stateDescription(version) {
      const state = this.stateLabel(version);
      if (version.state === 'EXTRACTING') return this.$t('m.KA_Desc_Extracting');
      if (version.state === 'PENDING_REVIEW') return this.$t('m.KA_Desc_Pending_Review');
      if (version.state === 'INDEXED' && version.jobState === 'DONE') return this.$t('m.KA_Desc_Indexed');
      if (version.lastError === 'INVALID_CONTENT') return this.$t('m.KA_Desc_Invalid');
      if (version.jobState === 'FAILED') return this.$t('m.KA_Desc_Failed');
      return state + (version.attempts ? this.$t('m.KA_Attempts_Suffix', { n: version.attempts }) : '');
    },
    convertText() {
      if (this.form.format !== 'text' || this.saving || this.busy || this.conflict || this.fileLoading) return;
      const content = plainTextToMarkdown(this.form.content);
      if (Array.from(content).length > this.contentLimit) {
        this.error = '转换后的 Markdown 超过 20 万字，请先拆分正文。';
        return;
      }
      this.form = { ...this.form, format: 'markdown', content };
      this.error = '';
    },
    triggerFilePicker() {
      if (this.saving || this.busy || this.conflict || this.fileLoading) return;
      if (this.$refs.file) this.$refs.file.click();
    },
    onFileDrop(event) {
      this.dragActive = false;
      const files = event.dataTransfer && event.dataTransfer.files;
      if (files && files.length) this.handleSelectedFile(files[0]);
    },
    importFile(event) {
      const file = event.target.files[0];
      event.target.value = '';
      if (file) this.handleSelectedFile(file);
    },
    async handleSelectedFile(file) {
      if (!file || this.saving || this.busy || this.fileLoading || this.conflict) return;
      const isPdf = /\.pdf$/i.test(file.name);
      if (!/\.(md|markdown|txt|pdf)$/i.test(file.name) || file.size > (isPdf ? pdfLimits.bytes : 1048576)) { this.error = '请选择 128 MiB 以内的 PDF，或 1 MiB 以内的 Markdown / TXT 文件。'; return; }
      const identity = this.identity, epoch = this.editorEpoch; this.fileLoading = true;
      try {
        const text = isPdf ? '' : new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer());
        if (!this.current(identity, epoch)) return;
        const content = /\.txt$/i.test(file.name) ? plainTextToMarkdown(text) : text;
        if (Array.from(content).length > 200000 || content.includes('\0')) throw Error('invalid text');
        if (this.form.content.trim() || this.pdfFile || this.sourceInfo) await this.$confirm('导入文件将替换当前正文；已保存版本仍会保留。继续导入？', '替换正文', { confirmButtonText: this.$t('m.KA_Confirm_Continue'), cancelButtonText: this.$t('m.KA_Cancel') });
        if (!this.current(identity, epoch)) return;
        this.pdfFile = isPdf ? file : null; this.attachmentId = isPdf ? requestId() : ''; this.sourceInfo = null;
        this.uploadedTextFileName = isPdf ? '' : file.name;
        this.previewImportedText = false;
        this.form = { ...this.form, content, format: isPdf ? 'pdf' : 'markdown', ocr: false, reviewedOcr: false, reviewedPdf: false }; this.$delete(this.form, 'sourceVersion');
        if (!this.form.title.trim()) this.form.title = Array.from(file.name.replace(/\.(md|markdown|txt|pdf)$/i, '')).slice(0, 200).join('');
        this.error = '';
      } catch (error) { if (this.current(identity, epoch) && error !== 'cancel' && error !== 'close') this.error = '无法读取文件，请使用 UTF-8 文本，正文最多 20 万字。'; }
      finally { if (this.current(identity, epoch)) this.fileLoading = false; }
    },
    clearPdfTransfer() {
      clearInterval(this.pdfClock);
      this.pdfTransfer = null;
    },
    async uploadPdf(metadata) {
      const file = this.pdfFile;
      const transfer = { percent: 0, seconds: 0 };
      const start = Date.now();
      this.pdfTransfer = transfer;
      this.pdfClock = setInterval(() => { transfer.seconds = Math.floor((Date.now() - start) / 1000); }, 1000);
      try {
        return await api.knowledgeUploadPdf(this.selectedId, file, { ...metadata, fileName: file.name, ocr: this.form.ocr }, event => {
          const total = event.total || file.size;
          if (total > 0) transfer.percent = Math.min(100, Math.floor(event.loaded * 100 / total));
        });
      } finally {
        if (this.pdfTransfer === transfer) this.clearPdfTransfer();
      }
    },
    async cleanCurrentContent() {
      if (this.saving || this.busy || this.cleaning || !this.form.content || !this.form.content.trim()) return;
      const identity = this.identity, epoch = this.editorEpoch;
      this.cleaning = true; this.error = '';
      try {
        const data = responseData(await api.knowledgeCleanText({ format: this.form.format, content: this.form.content }));
        if (!this.current(identity, epoch)) return;
        if (data.changed) {
          this.form = {
            ...this.form,
            content: data.content,
            ...(this.form.format === 'pdf' ? { reviewedPdf: true } : {}),
            ...(this.form.format === 'video' ? { reviewedVideo: true } : {}),
          };
          this.$message.success(this.$t('m.KA_Clean_Done'));
        } else {
          this.$message.info(this.$t('m.KA_Clean_No_Change'));
        }
      } catch (error) {
        if (this.current(identity, epoch)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, epoch)) this.cleaning = false;
      }
    },
    async proofreadCurrentVideo() {
      if (this.saving || this.busy || this.cleaning || this.proofreading || this.form.format !== 'video' || !this.form.content) return;
      const identity = this.identity, epoch = this.editorEpoch;
      this.proofreading = true; this.error = '';
      try {
        const model = responseData(await api.aiSettings());
        if (!this.current(identity, epoch)) return;
        if (model && model.contestBlocked) {
          this.$message.warning(this.$t('m.KV_Proofread_Contest_Blocked'));
          return;
        }
        if (!model || !model.configured || !model.fingerprint) {
          this.$message.info(this.$t('m.KV_Proofread_No_Model'));
          return;
        }
        try {
          await this.$confirm(
            this.$t('m.KV_Proofread_Confirm', { model: model.model }),
            this.$t('m.KV_Proofread_Btn'),
            { confirmButtonText: this.$t('m.KA_Confirm_Continue'), cancelButtonText: this.$t('m.KA_Cancel'), type: 'info' }
          );
        } catch (_) {
          return;
        }
        if (!this.current(identity, epoch)) return;
        const submitted = responseData(await api.knowledgeProofreadVideo({
          requestId: requestId(),
          content: this.form.content,
          title: this.form.title || '',
          modelFingerprint: model.fingerprint,
          allowModelExcerpts: true,
        }));
        if (!this.current(identity, epoch)) return;
        const data = submitted && submitted.jobId
          ? await pollKnowledgeAsyncJob(submitted.jobId, {
            isCancelled: () => !this.current(identity, epoch),
          })
          : submitted;
        if (!data || !this.current(identity, epoch)) return;
        this.form = { ...this.form, content: data.content, reviewedVideo: true };
        if (data.failedBatches > 0) {
          this.$message.warning(this.$t('m.KV_Proofread_Partial', { changed: data.changedCount, total: data.totalSegments, failed: data.failedBatches }));
        } else {
          this.$message.success(this.$t('m.KV_Proofread_Done', { changed: data.changedCount, total: data.totalSegments }));
        }
      } catch (error) {
        if (this.current(identity, epoch)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, epoch)) this.proofreading = false;
      }
    },
    async approveIndex() {
      if (this.saving || this.busy || this.dirty || this.conflict || !this.selectedId || !this.selectedVersion) return;
      const identity = this.identity, epoch = this.editorEpoch;
      try {
        await this.$confirm(this.$t('m.KA_Approve_Index_Confirm'), this.$t('m.KA_Cmd_Title'), {
          confirmButtonText: this.$t('m.KA_Confirm_Continue'),
          cancelButtonText: this.$t('m.KA_Cancel'),
          type: 'info',
        });
      } catch (_) {
        return;
      }
      if (!this.current(identity, epoch)) return;
      this.detailRequest++; this.busy = true; this.error = '';
      try {
        const data = responseData(await api.knowledgeApproveIndex(this.selectedId, this.selectedVersion, { expectedRevision: this.loadedRevision }));
        if (!this.current(identity, epoch)) return;
        this.detail = data;
        this.loadedRevision = data.revision;
        await this.loadVersion(this.selectedVersion, identity, epoch);
        this.markAuthoringClean();
        this.$message.success(this.$t('m.KA_Approve_Index_Success'));
        this.loadList();
      } catch (error) {
        if (this.current(identity, epoch)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, epoch)) this.busy = false;
      }
    },
    async save() {
      if (this.saving || this.busy || this.fileLoading || this.conflict || !this.canMaintain || !this.form.title.trim() || !this.hasBody) return;
      if (this.form.format === 'video') { try { videoTranscript(this.form.content); } catch (error) { this.error = error.message; return; } }
      if (this.contentLength > this.contentLimit || this.form.content.includes('\0')) { this.error = (this.form.format === 'pdf' ? 'PDF 文字最多 100 万字' : '正文最多 20 万字') + '，不能包含 NUL 字符。'; return; }
      const identity = this.identity, epoch = this.editorEpoch; this.detailRequest++; this.saving = true; this.error = '';
      const wasPdfUpload = !!this.pdfFile;
      const metadata = { title: this.form.title, visibility: this.detail ? this.detail.visibility : this.form.visibility, requestId: this.nonce, expectedRevision: this.loadedRevision };
      try {
        const response = this.pdfFile ? await this.uploadPdf(metadata)
          : await api.knowledgeUpload(this.selectedId, { ...this.form, ...metadata, content: this.form.format === 'pdf' && !this.form.reviewedPdf || this.form.format === 'video' && !this.form.reviewedVideo ? undefined : this.form.content });
        const data = responseData(response); if (!this.current(identity, epoch)) return;
        this.selectedId = data.id; this.detail = data; this.loadedRevision = data.revision; this.indexConfigured = data.indexConfigured;
        this.selectedVersion = data.requestedVersion || data.latestVersion;
        this.pdfFile = null; this.attachmentId = ''; this.markAuthoringClean();
        this.loadList();
        try {
          await this.loadVersion(this.selectedVersion, identity, epoch);
        } catch (error) {
          if (this.current(identity, epoch)) { this.savedReadError = true; this.error = this.$t('m.KA_Saved_Read_Err'); }
          return;
        }
        if (this.current(identity, epoch)) { this.markAuthoringClean(); this.$message.success(wasPdfUpload ? this.$t('m.KA_Pdf_Async_Success') : this.$t('m.KA_Save_Success')); }
      } catch (error) {
        if (this.current(identity, epoch)) this.error = this.pdfFile && (error.code === 'ECONNABORTED' || !error.response && !error.data)
          ? '未收到服务器的保存确认。请刷新资料列表核对，也可以用相同的文件和设置重试。' : errorMessage(error);
      }
      finally { if (this.current(identity, epoch)) this.saving = false; }
    },
    async reextractPdf() {
      if (!this.selectedId || !this.sourceInfo || this.saving || this.busy || this.dirty || this.conflict) return;
      const id = this.selectedId, version = this.selectedVersion, identity = this.identity, epoch = this.editorEpoch;
      try {
        await this.$confirm('从这个版本的存档 PDF 提取文字和目录，保存为待检查的版本。继续？', this.$t('m.KA_Pdf_Reextract'),
          { type: 'info', confirmButtonText: this.$t('m.KA_Confirm_Continue'), cancelButtonText: this.$t('m.KA_Cancel') });
      } catch (_) { return; }
      if (!this.current(identity, epoch) || this.busy || this.dirty || this.conflict) return;
      this.busy = this.reextracting = true; this.error = '';
      try {
        const data = responseData(await api.knowledgeReextractPdf(id, version, {
          expectedRevision: this.loadedRevision, requestId: this.nonce, async: true,
        }));
        if (!this.current(identity, epoch)) return;
        this.detailRequest++;
        this.detail = data; this.loadedRevision = data.revision;
        await this.loadVersion(data.requestedVersion || data.latestVersion, identity, epoch);
        if (!this.current(identity, epoch)) return;
        this.markAuthoringClean();
        this.loadList();
        this.$message.success(this.$t('m.KA_Pdf_Async_Success'));
      } catch (error) {
        if (this.current(identity, epoch)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, epoch)) this.busy = this.reextracting = false;
      }
    },
    async downloadOriginal() {
      if (!this.canMaintain || !this.sourceInfo || this.pdfFile || this.downloading) return;
      const identity = this.identity, epoch = this.editorEpoch, name = this.sourceInfo.name;
      this.downloading = true; this.error = '';
      try { const blob = await knowledgePdfBlob(await api.knowledgeOriginal(this.selectedId, this.selectedVersion, true)); if (this.current(identity, epoch)) saveKnowledgePdf(blob, name); }
      catch (error) { if (this.current(identity, epoch)) this.error = errorMessage(error); }
      finally { if (this.current(identity, epoch)) this.downloading = false; }
    },
    async openLectureDraft(draft) {
      this.showLectureDraft = false;
      this.$message.success('草稿已保存，请校订后发布。');
      this.loadList();
      await this.openDocument(draft.id);
    },
    publishVersion() {
      const extra = { version: this.selectedVersion };
      if (this.lectureOrigin) {
        extra.reviewedLecture = true;
        const scope = this.detail.visibility === 'PUBLIC' ? this.$t('m.KA_Vis_Public') : this.$t('m.KA_Vis_Admin');
        return this.command('publish', extra, '确认已逐段校订讲义正文？发布范围为' + scope + '。', this.$t('m.KA_Publish_Reviewed_Btn'));
      }
      return this.command('publish', extra, this.$t('m.KA_Publish_Btn') + ' v' + this.selectedVersion + '?');
    },
    async changeVisibility(visibility) { await this.command('visibility', { visibility }, this.$t('m.KA_Visibility_Hint')); },
    async command(action, extra, message, confirmButtonText) { if (this.saving || this.busy || this.dirty || this.conflict || !this.canMaintain) return; const identity = this.identity, epoch = this.editorEpoch; try { await this.$confirm(message, this.$t('m.KA_Cmd_Title'), { confirmButtonText: confirmButtonText || this.$t('m.KA_Confirm_Continue'), cancelButtonText: this.$t('m.KA_Cancel'), type: 'warning' }); if (!this.current(identity, epoch)) return; this.detailRequest++; this.busy = true; const data = responseData(await api.knowledgeChange(this.selectedId, action, { expectedRevision: this.loadedRevision, ...extra })); if (!this.current(identity, epoch)) return; if (action === 'delete') this.resetEditor(); else { this.detail = data; this.loadedRevision = data.revision; this.form.visibility = data.visibility; this.markAuthoringClean(); } this.$message.success(action === 'publish' ? this.$t('m.KA_Cmd_Published') : action === 'unpublish' ? this.$t('m.KA_Cmd_Unpublished') : action === 'delete' ? this.$t('m.KA_Cmd_Deleted') : action === 'visibility' ? this.$t('m.KA_Cmd_Visibility') : this.$t('m.KA_Cmd_Requeued')); this.loadList(); } catch (error) { if (this.current(identity, epoch) && error !== 'cancel' && error !== 'close') this.error = errorMessage(error); } finally { if (this.current(identity, epoch)) this.busy = false; } },
  },
};
</script>
<style scoped>
.pdf-review-comparing { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 24px; align-items: start; }
.pdf-review-comparing > .knowledge-pdf-preview { position: sticky; top: 90px; }
@media (max-width: 1200px) { .pdf-review-comparing { grid-template-columns: minmax(0, 1fr); gap: 12px; } .pdf-review-comparing > .knowledge-pdf-preview { position: static; } }
.knowledge-admin { max-width: 1540px; }
.knowledge-admin > .knowledge-heading { padding-right: 56px; }
.knowledge-meta-bar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px 14px; margin-bottom: 10px; }
.knowledge-meta-group { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.knowledge-meta-version { width: 148px; }
.knowledge-meta-visibility { width: 112px; }
.knowledge-meta-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.knowledge-meta-actions .el-button { margin-left: 0; }
.knowledge-lecture-origin-strip { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; padding: 8px 12px; margin: 0 0 12px; border: 1px solid var(--line); border-radius: 8px; background: var(--soft); font-size: 13px; line-height: 1.5; overflow-wrap: anywhere; }
.lecture-origin-link { color: var(--accent); font-weight: 500; text-decoration: none; }
.lecture-origin-link:hover { text-decoration: underline; }
.knowledge-md-switch { display: inline-flex; }
.knowledge-md-preview { max-height: 560px; overflow: auto; padding: 14px 18px; border: 1px solid var(--line); border-radius: 8px; background: var(--surface, #fff); }
.knowledge-admin-tabs { margin-top: 8px; }
.knowledge-admin-tabs /deep/ .el-tabs__header { margin-bottom: 18px; }
.knowledge-admin-tabs /deep/ .el-tabs__item { font-weight: 500; height: 42px; line-height: 42px; }
.knowledge-admin-tabs /deep/ .el-tabs__item.is-active { font-weight: 600; }
.knowledge-tab-badge { margin-left: 6px; vertical-align: middle; }
.knowledge-tab-badge /deep/ .el-badge__content { top: -1px; border: 0; }
.knowledge-admin-layout { display: grid; grid-template-columns: minmax(250px, 330px) minmax(0, 1fr); gap: 24px; align-items: start; }
.knowledge-admin .knowledge-toolbar { flex-wrap: nowrap; gap: 8px; }
.knowledge-admin-row { width: 100%; text-align: left; border: 0; border-bottom: 1px solid var(--line); background: transparent; padding: 18px 10px; color: var(--text); cursor: pointer; }
.knowledge-admin-row.selected { background: var(--soft); box-shadow: inset 3px 0 var(--accent); }
.knowledge-admin-row strong { display: block; line-height: 1.7; overflow-wrap: anywhere; }
.knowledge-admin-row > span { display: flex; justify-content: space-between; flex-wrap: wrap; gap: 6px; font-size: 13px; margin-top: 8px; }
.knowledge-admin-row small { display: block; color: var(--muted); margin-top: 8px; }
.knowledge-admin-editor { scroll-margin-top: 100px; }
.knowledge-editor-heading { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.knowledge-editor-heading h3, .knowledge-publication h3 { margin: 0; font-size: 20px; }
.knowledge-editor-options { display: flex; flex-wrap: wrap; align-items: flex-start; gap: 18px; }
.knowledge-editor-options .el-select { width: 170px; }
.knowledge-create-mode { display: inline-flex; }
.knowledge-review-banner { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; padding: 14px 16px; margin: 12px 0 18px; border: 1px solid var(--accent); border-radius: 10px; background: var(--soft); }
.knowledge-review-banner p { margin: 0; color: var(--text); }
.knowledge-review-toolbar { display: flex; align-items: flex-start; justify-content: space-between; flex-wrap: wrap; gap: 12px; margin-bottom: 10px; }
.knowledge-review-toolbar h4 { margin: 0 0 4px; }
.knowledge-body-label-row { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.knowledge-save-block { margin: 22px 0; }
.knowledge-save-block .knowledge-editor-save { margin: 12px 0 0; }
.knowledge-review-queue { padding: 22px; }
.review-group { margin-top: 20px; }
.review-group h4 { margin: 0 0 12px; font-size: 15px; color: var(--text); }
.review-card-list { display: flex; flex-direction: column; gap: 10px; }
.review-card { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 14px 16px; border: 1px solid var(--line); border-radius: 10px; background: var(--soft); }
.review-card-main { min-width: 0; flex: 1; }
.review-card-main strong { display: block; margin-bottom: 6px; overflow-wrap: anywhere; }
.review-card-meta { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; font-size: 12px; color: var(--muted); }
.review-mini-progress { margin-top: 8px; max-width: 320px; }
.knowledge-dropzone { display: flex; flex-direction: column; align-items: center; justify-content: center; text-align: center; gap: 8px; padding: 34px 20px; margin-bottom: 22px; border: 1.5px dashed var(--line); border-radius: 10px; background: var(--soft); cursor: pointer; transition: border-color 0.2s, background-color 0.2s; }
.knowledge-dropzone:hover, .knowledge-dropzone.active, .knowledge-dropzone:focus-visible { border-color: var(--accent); outline: none; }
.knowledge-dropzone.disabled { opacity: 0.6; cursor: not-allowed; }
.knowledge-dropzone i { font-size: 32px; color: var(--accent); }
.knowledge-dropzone strong { font-size: 14px; color: var(--text); }
.knowledge-dropzone p { margin: 0 0 6px; font-size: 12px; color: var(--muted); }
.knowledge-file { display: none; }
.knowledge-source-panel { padding: 18px; margin-bottom: 22px; border: 1px solid var(--line); background: var(--soft); border-radius: 10px; line-height: 1.8; overflow-wrap: anywhere; }
.pdf-import-heading { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; }
.pdf-transfer { margin: 12px 0; }
.pdf-page-hint { display: block; margin-bottom: 6px; }
.pdf-review-nav { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; margin-bottom: 10px; }
.pdf-outline-select { min-width: 220px; flex: 1; max-width: 360px; }
.pdf-outline-page { float: right; margin-left: 10px; }
.pdf-page-collapsed { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 10px 14px; margin: 10px 0; border: 1px dashed var(--line); border-radius: 8px; background: var(--soft); color: var(--muted); font-size: 13px; }
.pdf-page-collapsed strong { color: var(--text); }
.pdf-page-collapsed-actions { display: inline-flex; align-items: center; gap: 8px; white-space: nowrap; }
.video-saved-toolbar { margin: 8px 0 14px; }
.knowledge-ingest-progress { margin: 10px 0 16px; color: var(--muted); }
.knowledge-ingest-progress .el-progress { margin-top: 6px; }
.knowledge-index-status { padding: 12px 16px; border-left: 3px solid var(--accent); background: var(--soft); }
.knowledge-source-panel small { display: block; color: var(--muted); }
.knowledge-admin /deep/ .el-textarea__inner { font-family: Consolas, 'Microsoft YaHei', monospace; line-height: 1.85; }
.knowledge-editor-save { margin: 22px 0; }
.knowledge-publication { margin-top: 24px; padding-top: 24px; border-top: 1px solid var(--line); }
.knowledge-publication .knowledge-actions { margin-top: 18px; }
.knowledge-attach-panel { margin-top: 18px; padding: 14px 16px; border: 1px solid var(--line); border-radius: 10px; background: var(--soft); }
.knowledge-attach-panel h4 { margin: 0 0 6px; font-size: 14px; color: var(--text); }
.knowledge-attach-panel p { margin: 0 0 10px; font-size: 13px; }
.knowledge-attach-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.knowledge-attach-controls .el-select { min-width: 240px; }
.knowledge-delete { color: var(--knowledge-danger); }
@media (max-width: 980px) { .knowledge-admin-layout { grid-template-columns: 1fr; } .knowledge-admin-list { max-height: 300px; overflow: auto; } }
@media (max-width: 760px) { .knowledge-admin > .knowledge-heading { padding-right: 0; } }
</style>
