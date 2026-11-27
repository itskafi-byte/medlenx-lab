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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PharmacyVisitSheet(vm: FieldWorkViewModel, onClose: () -> Unit) {
    val member = vm.captureMember()
    val profileFlow = remember(vm.uid) { vm.graph.profileDao.observe(vm.uid) }
    val profile by profileFlow.collectAsState(initial = null)
    var name by remember { mutableStateOf("") }; var chemist by remember { mutableStateOf("") }
    var territory by remember { mutableStateOf(member?.territory.orEmpty()) }; var district by remember { mutableStateOf(member?.district.orEmpty()) }
    var stock by remember { mutableStateOf("IN_STOCK") }; var brands by remember { mutableStateOf("") }
    LaunchedEffect(profile) {
        if (territory.isBlank()) territory = profile?.territory.orEmpty()
    }
    var competitor by remember { mutableStateOf("") }; var amount by remember { mutableStateOf("") }; var notes by remember { mutableStateOf("") }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) vm.refreshGps()
    }
    LaunchedEffect(Unit) { vm.refreshGps() }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Log pharmacy visit", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(name, { name = it }, label = { Text("Pharmacy name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(chemist, { chemist = it }, label = { Text("Chemist name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(territory, { territory = it }, label = { Text("Territory") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(district, { district = it }, label = { Text("District") }, modifier = Modifier.fillMaxWidth())
            Text("Stock status")
            listOf("IN_STOCK", "LOW_STOCK", "OUT_OF_STOCK").forEach { value ->
                Row { RadioButton(selected = stock == value, onClick = { stock = value }); Text(value.replace('_', ' ')) }
            }
            OutlinedTextField(brands, { brands = it }, label = { Text("Out-of-stock brands") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(competitor, { competitor = it }, label = { Text("Fast-moving competitor drug") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(amount, { amount = it }, label = { Text("Order amount (BDT)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
            Text("GPS is optional and captured when permission and a recent fix are available.", style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.TextButton(onClick = {
                locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Text("Allow / refresh optional GPS") }
            vm.gpsFix?.let { Text("GPS pin: ${it.lat}, ${it.lng}", style = MaterialTheme.typography.bodySmall) }
            vm.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            PrimaryAction(onClick = { vm.savePharmacy(name, chemist, territory, district, stock, brands, competitor, amount, notes, onClose) }, enabled = !vm.busy) { Text("Save visit") }
            Spacer(Modifier.height(20.dp))
        }
    }
}
