package com.medlenx.lab.ui.screens.field

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.medlenx.lab.ui.components.PrimaryAction
import com.medlenx.lab.ui.components.EnterpriseCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.local.DailyCallReportEntity
import java.time.LocalDate

@Composable
fun DcrSubmissionCard(vm: FieldWorkViewModel, day: LocalDate, morning: Int, evening: Int, pharmacies: Int,
                      scans: Int, orders: Double, reports: List<DailyCallReportEntity>) {
    var feedback by remember(day) { mutableStateOf("") }
    EnterpriseCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("End-of-day DCR · $day", style = MaterialTheme.typography.titleMedium)
            Text("Morning calls $morning · Evening calls $evening\nPharmacies $pharmacies · Rx scans $scans\nOrders BDT ${String.format(java.util.Locale.US, "%.2f", orders)}")
            OutlinedTextField(feedback, { feedback = it }, label = { Text("Market feedback") }, modifier = Modifier.fillMaxWidth())
            PrimaryAction(onClick = { vm.submitReport(day, morning, evening, pharmacies, scans, orders, feedback) }, enabled = !vm.busy) { Text("Submit DCR to AM/ASM") }
            vm.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    Text("Recent reports", style = MaterialTheme.typography.titleMedium)
    reports.take(15).forEach { report ->
        EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
            Text(report.reportDate)
            Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer) {
                Text("${report.status} · ${report.syncStatus}", modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
            }
            if (report.status == "REVIEWED") Text("AM/ASM feedback: ${report.asmFeedback.ifBlank { "No feedback" }}")
        } }
    }
}
