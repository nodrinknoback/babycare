package com.zero.babycare.growth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.zero.babycare.growth.model.GrowthMetric
import com.zero.babycare.growth.model.GrowthUiState
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babycare.home.record.event.OtherRecordsController
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.ext.getAppString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * 成长页 ViewModel：一次读出三个指标，分段切换只换显示。
 *
 * 需要 Application：WHO 数据表在 assets 里，文案按当前应用语言组装（LanguageManager.localizedContext）。
 * 测量的新增、修改、删除走「其他记录」同一套编排，结果由页面显示「已记录 / 已修改 / 已删除 … · 撤销」。
 */
class GrowthViewModel @JvmOverloads constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    injectedRepository: BabyRepository? = null
) : AndroidViewModel(application) {

    private val repository = injectedRepository ?: BabyRepository(application)
    private val loader = GrowthContentLoader(application, repository)

    internal val otherRecords = OtherRecordsController(viewModelScope, { repository })

    private val _uiState = MutableStateFlow(GrowthUiState(metric = restoreMetric()))
    val uiState: StateFlow<GrowthUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        // 在别处（首页、通知、统计页）保存了测量，回到这里时内容已经是新的
        viewModelScope.launch {
            BabyRecordChangeBus.changes.collect { changedBabyId ->
                val babyId = _uiState.value.babyId
                if (babyId > 0 && (changedBabyId == babyId || changedBabyId == BabyRecordChangeBus.ALL_BABIES_CHANGED)) load()
            }
        }
    }

    fun setBabyId(babyId: Int) {
        if (_uiState.value.babyId == babyId) return
        // 换宝宝时旧内容不能冒充新宝宝的曲线
        _uiState.update { it.copy(babyId = babyId, content = null, errorMessage = null) }
        load()
    }

    fun selectMetric(metric: GrowthMetric) {
        if (_uiState.value.metric == metric) return
        savedStateHandle[KEY_METRIC] = metric.name
        _uiState.update { it.copy(metric = metric) }
    }

    fun refreshData() = load()

    /** 回到页面时跨过了午夜：月龄和横轴窗口按新的一天重算。 */
    fun onResumed() {
        val loaded = _uiState.value.content?.loadedDate ?: return
        if (loaded != LocalDate.now(ZoneId.systemDefault())) load()
    }

    /** 右上角「+」：打开当前指标的小表单，带上次的值作提示。 */
    fun addMeasurement() {
        val babyId = _uiState.value.babyId.takeIf { it > 0 } ?: return
        otherRecords.pick(babyId, _uiState.value.metric.eventType)
    }

    fun editMeasurement(recordId: Int) = otherRecords.openEdit(recordId)

    /** 小表单保存：新增的记录还没有宝宝 ID，记给当前宝宝；修改沿用原记录的宝宝。 */
    fun saveMeasurement(record: EventRecord) {
        val babyId = if (record.eventId == 0) _uiState.value.babyId else record.babyId
        if (babyId > 0) otherRecords.save(babyId, record)
    }

    /** 长按「删除」：不弹确认，删除后可以撤销。 */
    fun deleteMeasurement(recordId: Int) {
        val babyId = _uiState.value.babyId.takeIf { it > 0 } ?: return
        otherRecords.deleteRecord(TimerRecordKind.EVENT, recordId, babyId)
    }

    private fun load() {
        val babyId = _uiState.value.babyId
        loadJob?.cancel()
        if (babyId <= 0) {
            _uiState.update { it.copy(content = null, isLoading = false, errorMessage = null) }
            return
        }
        _uiState.update { it.copy(isLoading = true) }
        val zone = ZoneId.systemDefault()
        loadJob = viewModelScope.launch {
            try {
                val content = loader.load(babyId, LocalDate.now(zone), zone)
                currentCoroutineContext().ensureActive()
                if (_uiState.value.babyId == babyId) {
                    _uiState.update { it.copy(content = content, isLoading = false, errorMessage = null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (_uiState.value.babyId == babyId) {
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = getApplication<Application>().getAppString(
                            com.zero.common.R.string.data_load_failed))
                    }
                }
            }
        }
    }

    private fun restoreMetric(): GrowthMetric = savedStateHandle.get<String>(KEY_METRIC)
        ?.let { name -> GrowthMetric.entries.firstOrNull { it.name == name } } ?: GrowthMetric.WEIGHT

    private companion object {
        const val KEY_METRIC = "growth_metric"
    }
}
