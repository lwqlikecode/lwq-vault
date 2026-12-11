package com.lwq.baoku.feature.corpus

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lwq.baoku.core.data.CorpusRepository
import com.lwq.baoku.core.data.corpusRepository
import com.lwq.baoku.core.data.model.CorpusEntry
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * State holder for the corpus list.
 *
 * Every write goes straight to the repository and the list follows the DAO's flow, so the
 * screen never holds a copy of the rows it could drift from.
 */
class CorpusViewModel(private val repo: CorpusRepository) : ViewModel() {

    val entries: StateFlow<List<CorpusEntry>> = repo.observeAll()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    fun add(text: String, note: String) {
        if (text.isBlank()) return
        viewModelScope.launch { repo.add(text, note) }
    }

    fun update(id: Long, text: String, note: String) {
        if (text.isBlank()) return
        viewModelScope.launch { repo.update(id, text, note) }
    }

    fun delete(id: Long) {
        viewModelScope.launch { repo.delete(id) }
    }

    fun clearAll() {
        viewModelScope.launch { repo.clearAll() }
    }

    companion object {
        fun factory(context: Context) = viewModelFactory {
            initializer { CorpusViewModel(corpusRepository(context)) }
        }
    }
}
