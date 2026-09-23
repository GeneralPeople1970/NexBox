package com.nexbox.app.view.list

import com.nexbox.app.util.NexLog

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.data.AppsRepository
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.data.CloneInstallSource
import com.nexbox.app.data.prepareCloneSource
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.CloneInstallReceipt
import com.nexbox.app.data.CloneInstallCoordinator
import com.nexbox.app.data.CurrentUserSelection
import top.niunaijun.blackbox.BlackBoxCore
import com.nexbox.app.R
import com.nexbox.app.util.getString
import com.nexbox.app.util.HostAppListAccessException
import com.nexbox.app.view.base.BaseViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 应用选择器的状态持有者。
 *
 * 数据来源复用 [AppsRepository] 既有的 `previewInstallList` → `getInstalledAppList`
 * → `installApk` 链路，这条链路在 Compose 重构中被删掉了调用方，但本身是完整的。
 */
class ListViewModel(
    private val repo: AppsRepository,
    private val captureDocumentTarget: (Int) -> CloneTarget = CloneInstallCoordinator::captureTarget
) : BaseViewModel() {

    val pendingClone = MutableLiveData<PendingCloneRequest?>()
    val installing = MutableLiveData(false)
    private var loadedTarget: CloneTarget? = null
    private var documentTarget: CloneTarget? = null

    val installedLiveData = MutableLiveData<List<InstalledAppBean>>()
    val loadError = MutableLiveData<String?>()
    val hostAccessBlocked = MutableLiveData(false)
    private var preparingDocument = false

    /**
     * 安装/卸载结果文案；null 表示当前没有待处理的事件。
     * 消费后请调用 [consumeInstallResult] 置空，避免旋转屏幕后重复弹 Toast。
     */
    val installResultLiveData = MutableLiveData<String?>()

    /**
     * 最近一次安装成功所落到哪个分身；null 表示无待处理事件。
     *
     * 确认创建新用户时，Bcore 在安装时创建目标环境，
     * 主界面需要据此把选中项切过去。消费后调用 [consumeInstalledUser]。
     */
    val installedUserLiveData = MutableLiveData<Int?>()

    /**
     * 宿主应用列表的扫描标志放在 [AppsRepository] 里（进程级共享），
     * 这里的锁只用来保证「检查—扫描—置位」这一步是原子的。
     *
     * 注意 `previewInstallList()` 内部本身就整体包在 `synchronized(mInstalledList)`
     * 里，因此并发的 `AbiUtils.isSupport()` 调用（其静态缓存是非同步的 HashMap）
     * 已经被串行化了；这个锁解决的是重复扫描，不是数据竞争。
     */
    private val hostScanMutex = Mutex()
    private val loadRequests = HostLoadRequests()
    private var loadJob: Job? = null

    /**
     * @param forceRefreshHost 强制重新扫描宿主应用列表。宿主安装了新应用后才需要，
     *   普通的「切换分身 / 安装完成后刷新」不需要重扫。
     */
    fun loadForUser(userId: Int, forceRefreshHost: Boolean = false) {
        val request = loadRequests.begin(forceRefreshHost)
        loadJob?.cancel()
        // Publish before starting the slow host/ABI scan, not only before badge lookup.
        loadingLiveData.value = true
        loadError.value = null
        hostAccessBlocked.value = false
        loadJob = viewModelScope.launch {
            try {
                val (target, apps) = withContext(Dispatchers.IO) {
                    val target = CloneInstallCoordinator.captureTarget(userId)
                    ensureHostPreviewLoaded(request.forceHostRefresh)
                    currentCoroutineContext().ensureActive()
                    val apps = repo.getInstalledAppList(userId)
                    CloneInstallCoordinator.validateTarget(target)
                    target to apps
                }
                if (loadRequests.isCurrent(request)) {
                    loadRequests.scanCompleted(request)
                    loadedTarget = target
                    installedLiveData.value = apps
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HostAppListAccessException) {
                if (loadRequests.isCurrent(request)) blockHostAccess()
            } catch (e: Exception) {
                NexLog.e("ListViewModel", "Could not load apps for user $userId", e)
                if (loadRequests.isCurrent(request)) {
                    loadedTarget = null
                    installedLiveData.value = emptyList()
                    loadError.value = e.message.orEmpty()
                }
            } finally {
                // A replaced request may finish its blocking I/O later. It cannot hide
                // the current request's progress or publish a list for the previous user.
                if (loadRequests.isCurrent(request)) loadingLiveData.value = false
            }
        }
    }

    /** 安装完成后刷新徽标状态，不需要重扫宿主。 */
    fun reloadForUser(userId: Int) = loadForUser(userId, forceRefreshHost = false)

    fun blockHostAccess() {
        loadRequests.begin(false)
        loadJob?.cancel()
        repo.invalidateHostPreview()
        loadedTarget = null
        installedLiveData.value = emptyList()
        loadingLiveData.value = false
        loadError.value = null
        hostAccessBlocked.value = true
    }

    /** An installed package is a request for another copy, never an implicit launch/update. */
    fun install(source: String, userId: Int) {
        val target = targetForAction(userId) ?: return
        install(source, target)
    }

    fun targetForAction(userId: Int): CloneTarget? {
        val target = loadedTarget
        if (loadingLiveData.value == true || target == null || target.userId != userId) {
            installResultLiveData.value = getString(R.string.clone_user_changed)
            return null
        }
        return target
    }

    /** Capture before opening DocumentsUI, not when its asynchronous result comes back. */
    suspend fun beginDocumentSelection(userId: Int): Boolean {
        if (preparingDocument || documentTarget != null || installing.value == true || pendingClone.value != null) return false
        preparingDocument = true
        return try {
            // DocumentsUI is independent of host enumeration, including on permission denial.
            val target = withContext(Dispatchers.IO) { captureDocumentTarget(userId) }
            if (installing.value == true || pendingClone.value != null) return false
            documentTarget = target
            true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            installResultLiveData.value = getString(R.string.clone_user_changed)
            false
        } finally { preparingDocument = false }
    }

    fun installDocument(source: String?) {
        val target = documentTarget
        documentTarget = null
        if (source == null) return
        if (target == null) {
            installResultLiveData.value = getString(R.string.clone_user_changed)
            return
        }
        install(source, target)
    }

    private fun install(source: String, target: CloneTarget) {
        if (installing.value == true || pendingClone.value != null) return
        installing.value = true
        viewModelScope.launch {
            var prepared: CloneInstallSource? = null
            try {
                val duplicate = withContext(Dispatchers.IO) {
                    val request = prepareCloneSource(source).also { prepared = it }
                    synchronized(UsersRepository.mutationLock) {
                        if (CloneInstallCoordinator.requiresNewUser(request, target)) true
                        else {
                            publishInstalled(CloneInstallCoordinator.install(request, target))
                            false
                        }
                    }
                }
                if (duplicate) {
                    pendingClone.value = PendingCloneRequest(checkNotNull(prepared), target)
                    prepared = null
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { installResultLiveData.value = getString(R.string.install_fail, e.message.orEmpty()) }
            finally { prepared?.close(); installing.value = false }
        }
    }

    fun confirmNewUser() {
        val request = pendingClone.value ?: return
        if (installing.value == true) return
        pendingClone.value = null
        installing.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    synchronized(UsersRepository.mutationLock) {
                        CloneInstallCoordinator.validateTarget(request.target)
                        publishInstalled(CloneInstallCoordinator.installInNewUser(request.source))
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { installResultLiveData.value = getString(R.string.install_fail, e.message.orEmpty()) }
            finally { request.source.close(); installing.value = false }
        }
    }

    fun cancelNewUser() {
        if (installing.value == true) return
        pendingClone.value?.source?.close()
        pendingClone.value = null
    }

    override fun onCleared() {
        pendingClone.value?.source?.close()
        super.onCleared()
    }

    fun uninstall(packageName: String, target: CloneTarget) {
        if (installing.value == true) return
        installing.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                CloneInstallCoordinator.uninstall(packageName, target)
                installResultLiveData.postValue(getString(R.string.uninstall_success))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { installResultLiveData.postValue(getString(R.string.user_action_failed)) }
            finally { installing.postValue(false) }
        }
    }

    private fun publishInstalled(receipt: CloneInstallReceipt) {
        CurrentUserSelection.select(receipt.target())
        installedUserLiveData.postValue(receipt.userId)
        installResultLiveData.postValue(getString(R.string.install_success))
    }

    fun consumeInstallResult() {
        installResultLiveData.value = null
    }

    fun consumeInstalledUser() {
        installedUserLiveData.value = null
    }

    private suspend fun ensureHostPreviewLoaded(force: Boolean) {
        if (!force && repo.isHostPreviewLoaded()) return
        hostScanMutex.withLock {
            if (force || !repo.isHostPreviewLoaded()) {
                check(repo.previewInstallList()) { "Could not scan installed host applications" }
            }
        }
    }
}

data class PendingCloneRequest(val source: CloneInstallSource, val target: CloneTarget)

internal data class HostLoadRequest(val generation: Long, val forceHostRefresh: Boolean)

/** Main-thread request ownership, including a forced refresh carried across cancellations. */
internal class HostLoadRequests {
    private var generation = 0L
    private var refreshPending = false

    fun begin(forceRefresh: Boolean): HostLoadRequest {
        refreshPending = refreshPending || forceRefresh
        return HostLoadRequest(++generation, refreshPending)
    }

    fun isCurrent(request: HostLoadRequest): Boolean = request.generation == generation

    fun scanCompleted(request: HostLoadRequest) {
        if (isCurrent(request) && request.forceHostRefresh) refreshPending = false
    }
}
