package com.multispace.app.features

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multispace.app.MultiSpaceApplication
import com.multispace.app.data.PrivateNoteEntity
import com.multispace.app.ui.MultiSpaceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Local private notepad inside MultiSpace's protected privacy workspace.
 */
class PrivateNotesActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = MultiSpaceApplication.instance.database.privacyDao()

        setContent {
            MultiSpaceTheme {
                val notes by dao.observeNotes().collectAsState(initial = emptyList())
                val scope = rememberCoroutineScope()
                var editing by remember { mutableStateOf<PrivateNoteEntity?>(null) }
                var showDialog by remember { mutableStateOf(false) }

                Scaffold(
                    floatingActionButton = {
                        FloatingActionButton(onClick = {
                            editing = null
                            showDialog = true
                        }) {
                            Icon(Icons.Default.Add, contentDescription = "新建私密笔记")
                        }
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(padding)
                            .padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(onClick = { finish() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                            Text(
                                "私密记事本 (${notes.size})",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        if (notes.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    "暂无私密笔记，点击右下角 + 号记录账号备忘或隐私内容",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(notes, key = { it.noteId }) { note ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                editing = note
                                                showDialog = true
                                            },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(note.title.ifBlank { "无标题" }, fontWeight = FontWeight.Bold)
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    note.content.take(80),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    "更新于 ${fmt.format(Date(note.updatedAt))}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFF38BDF8)
                                                )
                                            }
                                            IconButton(onClick = {
                                                scope.launch(Dispatchers.IO) { dao.deleteNote(note) }
                                            }) {
                                                Icon(Icons.Default.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showDialog) {
                    var title by remember(editing) { mutableStateOf(editing?.title.orEmpty()) }
                    var content by remember(editing) { mutableStateOf(editing?.content.orEmpty()) }
                    AlertDialog(
                        onDismissRequest = { showDialog = false },
                        title = { Text(if (editing == null) "新建私密笔记" else "编辑私密笔记") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = title,
                                    onValueChange = { title = it },
                                    label = { Text("标题") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = content,
                                    onValueChange = { content = it },
                                    label = { Text("正文内容") },
                                    minLines = 4,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            Button(onClick = {
                                val entity = PrivateNoteEntity(
                                    noteId = editing?.noteId ?: UUID.randomUUID().toString(),
                                    title = title.ifBlank { "私密备忘" },
                                    content = content,
                                    updatedAt = System.currentTimeMillis()
                                )
                                scope.launch(Dispatchers.IO) { dao.upsertNote(entity) }
                                showDialog = false
                            }) { Text("保存") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDialog = false }) { Text("取消") }
                        }
                    )
                }
            }
        }
    }
}
