package com.medlenx.lab.ui.screens.field

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.medlenx.lab.ui.components.PrimaryAction
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoctorCallSheet(vm: FieldWorkViewModel, session: String, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }; var specialty by remember { mutableStateOf("") }
    var brands by remember { mutableStateOf("") }; var samples by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }; var literature by remember { mutableStateOf(false) }
    LaunchedEffect(name) { vm.suggestDoctors(name) }
    LaunchedEffect(brands) { vm.suggestBrands(brands.substringAfterLast(',').trim()) }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) vm.refreshGps()
    }
    LaunchedEffect(Unit) { vm.refreshGps() }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Log doctor call · ${if (session == "MORNING") "Morning" else "Evening"}", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(name, { name = it }, label = { Text("Doctor name") }, modifier = Modifier.fillMaxWidth())
            vm.doctorSuggestions.forEach { (doctor, field) -> TextButton(onClick = { name = doctor; specialty = field }) { Text("$doctor · $field") } }
            OutlinedTextField(specialty, { specialty = it }, label = { Text("Specialty") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(brands, { brands = it }, label = { Text("Brands detailed (comma separated)") }, modifier = Modifier.fillMaxWidth())
            vm.brandSuggestions.take(4).forEach { brand -> TextButton(onClick = { brands = brands.substringBeforeLast(',', "").let { if (it.isBlank()) brand else "$it, $brand" } }) { Text(brand) } }
            OutlinedTextField(samples, { samples = it }, label = { Text("Samples distributed") }, modifier = Modifier.fillMaxWidth())
            Row { Checkbox(literature, { literature = it }); Text("Literature left") }
            OutlinedTextField(notes, { notes = it }, label = { Text("Competitor intelligence notes") }, modifier = Modifier.fillMaxWidth())
            Text("GPS is optional; a recent or fresh fix is used if location permission is available.", style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.TextButton(onClick = {
                locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Text("Allow / refresh optional GPS") }
            vm.gpsFix?.let { Text("GPS pin: ${it.lat}, ${it.lng}", style = MaterialTheme.typography.bodySmall) }
            vm.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            PrimaryAction(onClick = { vm.saveCall(name, specialty, session, brands, samples, literature, notes, onClose) }, enabled = !vm.busy) { Text("Save call") }
            Spacer(Modifier.height(20.dp))
        }
    }
}
