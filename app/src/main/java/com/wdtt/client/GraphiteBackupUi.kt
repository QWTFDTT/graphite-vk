package com.wdtt.client

import android.net.Uri
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

@Composable
internal fun GraphiteUserBackupCard(server:ManagedServer,disabled:Boolean,onBusyChange:(Boolean)->Unit,onRestored:()->Unit){
 val context=LocalContext.current;val scope=rememberCoroutineScope()
 var busy by remember(server.id){mutableStateOf(false)};var message by remember(server.id){mutableStateOf("")}
 var dialog by remember(server.id){mutableStateOf("")};var password by remember{mutableStateOf("")};var confirmation by remember{mutableStateOf("")}
 var target by remember{mutableStateOf<Uri?>(null)};var input by remember{mutableStateOf<Uri?>(null)}
 var pending by remember{mutableStateOf<ByteArray?>(null)};var summary by remember{mutableStateOf("")}
 fun run(block:suspend()->Unit){busy=true;onBusyChange(true);scope.launch{try{block()}catch(e:CancellationException){throw e}catch(e:Exception){message=e.message?:"Операция не завершена"}finally{busy=false;onBusyChange(false)}}}
 val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->if(uri!=null){target=uri;password="";confirmation="";dialog="export"}}
 val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null){input=uri;password="";dialog="import"}}
 fun read(uri:Uri):ByteArray {val out=ByteArrayOutputStream();context.contentResolver.openInputStream(uri)?.use{s->val b=ByteArray(8192);while(true){val n=s.read(b);if(n<0)break;require(out.size()+n<=GraphiteBackupCrypto.LIMIT+128){"Слишком большой файл копии"};out.write(b,0,n)}}?:error("Не удалось открыть файл");return out.toByteArray()}
 Card(Modifier.fillMaxWidth()){
  Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
   Text("Резервная копия пользователей",style=MaterialTheme.typography.titleMedium)
   Text("Личные ключи, ссылки подписок, сроки, паузы, привязки устройств и лимиты. Файл шифруется вашим паролем; потерянный пароль восстановить нельзя. Нужен сохранённый SSH-доступ к выбранному VPS.",style=MaterialTheme.typography.bodySmall)
   OutlinedButton(enabled=!disabled&&!busy,onClick={save.launch("Graphite-users-"+java.text.SimpleDateFormat("yyyyMMdd-HHmm",java.util.Locale.US).format(java.util.Date())+".graphite")},modifier=Modifier.fillMaxWidth()){Text("Создать резервную копию")}
   OutlinedButton(enabled=!disabled&&!busy,onClick={open.launch(arrayOf("application/octet-stream","application/json","text/plain","*/*"))},modifier=Modifier.fillMaxWidth()){Text("Восстановить из резервной копии")}
   Text("Восстановление добавляет отсутствующих пользователей, не заменяет существующих и не продлевает сроки. IP, сертификаты, вход VK, SSH и ключ самого сервера не переносятся.",style=MaterialTheme.typography.bodySmall)
   if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
   if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall)
  }
 }
 if(dialog in listOf("export","import"))AlertDialog(onDismissRequest={if(!busy)dialog=""},title={Text(if(dialog=="export")"Защитить копию паролем" else "Открыть копию")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  Text(if(dialog=="export")"Не менее 10 символов. Сохраните пароль отдельно от файла." else "Введите пароль Graphite-копии. Для старого обычного JSON WDTT оставьте поле пустым; такой файл содержит незашифрованные ключи.")
  OutlinedTextField(password,{password=it},label={Text("Пароль копии")},visualTransformation=PasswordVisualTransformation(),enabled=!busy)
  if(dialog=="export")OutlinedTextField(confirmation,{confirmation=it},label={Text("Повторите пароль")},visualTransformation=PasswordVisualTransformation(),enabled=!busy)
 }},confirmButton={TextButton(enabled=!busy&&(dialog!="export"||(password.length>=10&&password==confirmation)),onClick={
  val exporting=dialog=="export";val chars=password.toCharArray();password="";confirmation="";dialog=""
  run{try{
   if(exporting){
    val raw=GraphiteUserBackup.export(context,server)
    val sealed=withContext(Dispatchers.Default){try{GraphiteBackupCrypto.seal(raw,chars)}finally{raw.fill(0)}}
    try{withContext(Dispatchers.IO){context.contentResolver.openOutputStream(target?:error("Файл не выбран"),"w")?.use{it.write(sealed)}?:error("Не удалось сохранить файл")};message="Зашифрованная копия пользователей сохранена. Храните пароль отдельно."}finally{sealed.fill(0)}
   }else{
    val raw=withContext(Dispatchers.IO){val bytes=read(input?:error("Файл не выбран"));try{GraphiteBackupCrypto.open(bytes,chars)}finally{bytes.fill(0)}}
    try{val result=GraphiteUserBackup.preview(context,server,raw);pending?.fill(0);pending=raw;summary="Будет добавлено: ${result.optInt("added")}. Уже существуют: ${result.optInt("existing")}. Истекшие пропущены: ${result.optInt("expired_skipped")}.";dialog="confirm"}catch(e:Exception){raw.fill(0);throw e}
   }
  }finally{chars.fill('\u0000')}}
 }){Text(if(dialog=="export")"Сохранить" else "Проверить копию")}},dismissButton={TextButton(enabled=!busy,onClick={dialog="";password="";confirmation=""}){Text("Отмена")}})
 if(dialog=="confirm")AlertDialog(onDismissRequest={pending?.fill(0);pending=null;dialog=""},title={Text("Восстановить пользователей?")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  Text(summary);Text("Сервер: ${server.name.ifBlank{server.ip}}. Если есть новые пользователи, VPN ненадолго прервётся. Перед записью сохраняется серверная копия для автоматического отката. Не закрывайте экран до результата.")
 }},confirmButton={TextButton(enabled=!busy,onClick={dialog="";val data=pending?:return@TextButton;pending=null;run{try{val result=GraphiteUserBackup.restore(context,server,data);message="Восстановлено пользователей: ${result.optInt("added")}. Существующие доступы сохранены.";onRestored()}finally{data.fill(0)}}}){Text("Восстановить")}},dismissButton={TextButton(onClick={pending?.fill(0);pending=null;dialog=""}){Text("Отмена")}})
 DisposableEffect(server.id){onDispose{pending?.fill(0)}}
}
