package com.esaudit.report;

import com.esaudit.repo.BlobRecord;
import com.esaudit.repo.BlobReference;
import com.esaudit.repo.ManifestError;
import com.esaudit.scan.ScanOptions;
import com.esaudit.scan.ScanSummary;
import com.esaudit.verify.VerificationResult;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

/** Monta o relatório Markdown de uma execução: contagens, manifestos ilegíveis, e um blast radius completo por blob problemático. */
public final class ReportWriter {

    public String toMarkdown(ScanOptions o, ScanSummary s) {
        StringBuilder md = new StringBuilder();
        md.append("# Relatório de auditoria de integridade — es-snapshot-audit\n\n");
        md.append("- Repositório: `").append(o.repoPath.toAbsolutePath()).append("`\n");
        md.append("- Gerado em: ").append(DateTimeFormatter.ISO_INSTANT.format(Instant.now())).append("\n");
        md.append("- Flags: `--full=").append(o.full).append(" --threads=").append(o.threads).append("`");
        if (!o.indexFilter.isEmpty()) {
            md.append(" `--index=").append(o.indexFilter).append("`");
        }
        md.append("\n\n");

        md.append("## Resumo\n\n");
        md.append("| Métrica | Valor |\n|---|---|\n");
        md.append("| Blobs únicos no catálogo | ").append(s.totalUniqueBlobs).append(" |\n");
        md.append("| Verificados nesta execução | ").append(s.verifiedThisRun).append(" |\n");
        md.append("| Pulados via cache (já OK) | ").append(s.skippedViaCache).append(" |\n");
        md.append("| OK | ").append(s.okCount).append(" |\n");
        md.append("| CORROMPIDOS | ").append(s.corruptCount).append(" |\n");
        md.append("| AUSENTES | ").append(s.missingCount).append(" |\n");
        md.append("| Inconclusivos (ERROR) | ").append(s.errorCount).append(" |\n");
        md.append("| Manifestos de snapshot ilegíveis | ").append(s.manifestErrors.size()).append(" |\n\n");

        if (!s.manifestErrors.isEmpty()) {
            md.append("## Metadados de snapshot ilegíveis\n\n");
            for (ManifestError me : s.manifestErrors) {
                md.append("- `").append(me.manifestPath).append("` (índice=").append(me.indexName)
                        .append(" shard=").append(me.shard).append(" snapshot=").append(me.snapshotName)
                        .append(") — ").append(me.reason).append("\n");
            }
            md.append("\n");
        }

        if (!s.problems.isEmpty()) {
            md.append("## Blobs com problema\n\n");
            for (VerificationResult r : s.problems) {
                md.append("### ").append(r.status).append(" — `").append(r.key).append("`\n\n");
                md.append("- Length esperado: ").append(r.expectedLength).append("\n");
                md.append("- Length lido: ").append(r.actualLength).append("\n");
                md.append("- Checksum do metadado: `").append(safe(r.metadataChecksumBase36)).append("`\n");
                md.append("- Checksum computado: `").append(safe(r.computedChecksumBase36)).append("`\n");
                md.append("- Checksum do footer: `").append(safe(r.footerChecksumBase36)).append("`\n");
                md.append("- Detalhe: ").append(r.detail).append("\n\n");

                BlobRecord rec = s.catalog.get(r.key.canonical());
                if (rec != null && !rec.references.isEmpty()) {
                    md.append("**Blast radius** (todas as referências a este blob):\n\n");
                    for (BlobReference ref : rec.references) {
                        md.append("- ").append(ref.describe()).append("\n");
                    }
                    md.append("\n");
                }
            }
        }

        md.append("## Exit codes\n\n");
        md.append("- `0`: nenhuma corrupção encontrada.\n");
        md.append("- `1`: erro de configuração/uso.\n");
        md.append("- `2`: corrupção/ausência confirmada, ou manifesto de snapshot ilegível.\n");
        md.append("- `3`: só erros inconclusivos (ERROR), sem corrupção confirmada.\n");
        md.append("- `4`: falha inesperada.\n");

        return md.toString();
    }

    private static String safe(String value) {
        return value != null ? value : "-";
    }
}
