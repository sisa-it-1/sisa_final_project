const reportStatuses = ["SUBMITTED", "APPROVED", "REJECTED"]

export function reportStatusLabel(t, status) {
  return t(reportStatuses.includes(status) ? `reports.${status}` : "common.unknownStatus")
}
