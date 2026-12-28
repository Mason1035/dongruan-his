<script setup lang="ts">
import { largeText as large, toggleText } from '../patientSize'
</script>
<template>
  <button type="button" class="large-type" aria-label="大字模式" :aria-pressed="large" @click="toggleText">
    {{ large ? '标准字' : '大字' }}
  </button>
</template>
<style scoped>
.large-type {
  flex: none;
  cursor: pointer;
  border: 1px solid var(--night-edge, #bad9d0);
  color: var(--night-copy-mint, #11635a);
  border-radius: 10px;
  font-weight: 580;
  padding: 5px 10px;
  min-height: 44px;
  white-space: nowrap;
}
.large-type[aria-pressed='true'] {
  background: var(--night-tint-mint, #dbede5);
}
</style>
<style>
@media screen {
  .care-large
    .entry.patient
    .entry-form
    :is(
      p,
      .selection-hint,
      .preview-slots,
      label,
      input:not([type='checkbox']),
      select,
      .primary,
      .entry-actions button
    ),
  .care-large .booking-dialog .first-slot,
  .care-large .encounter :is(.hint, button, .row, article),
  .care-large .result-sheet {
    font-size: 17px;
    line-height: 1.5;
  }
  .care-large .entry.patient .entry-form :is(input:not([type='checkbox']), select, .primary) {
    min-height: 50px;
  }
  .care-large .entry.patient .entry-form small {
    font-size: 15px;
  }
  .care-large :is(.care-app, .booking-dialog, .cashier, .encounter, .el-message-box) {
    font-size: 18px;
  }
  .care-large
    .care-app
    :is(
      .care-quick > *,
      .care-next,
      .visit-date,
      .visit-card a.link,
      button:not(.large-type),
      .patient-item,
      .file-row .row,
      .file-row button,
      .patient-item a,
      .care-person
    ),
  .care-large
    .booking-dialog
    :is(
      h3,
      .book-search input,
      .book-depts button,
      .book-doctor b,
      .book-confirm b,
      .book-confirm button,
      .book-now b,
      select
    ),
  .care-large .cashier :is(.pay-amount p, .pay-details, .pay-choices button, .el-dialog__footer button),
  .care-large .el-message-box :is(p, button) {
    font-size: 17px;
    line-height: 1.5;
  }
  .care-large .care-app :is(nav a, .tag, .phases li),
  .care-large
    .booking-dialog
    :is(
      .book-week span,
      .book-week b,
      .book-week small,
      .book-slots b,
      .book-slots small,
      .book-doctor small,
      .book-department,
      .book-tip,
      .book-confirm small
    ),
  .care-large .cashier :is(.pay-notice, .pay-amount small) {
    font-size: 15px;
  }
  .care-large .care-app .visit-room h2 {
    font-size: 21px;
  }
  .care-large .care-app .visit-number b {
    font-size: 29px;
  }
  .care-large .care-app :is(.visit-card a.link, .visit-card button, .care-quick > *, .file-row button) {
    min-height: 46px;
  }
}
@media screen and (max-width: 490px) {
  .care-large .care-app .care-quick {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .care-large .care-app .care-quick > * {
    flex-direction: row;
    justify-content: center;
  }
  .care-large .care-app .care-quick .appointment {
    grid-column: span 2;
  }
  .care-large .booking-dialog .book-depts {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .care-large .booking-dialog .book-depts button {
    min-height: 45px;
    padding-inline: 2px;
    text-wrap: balance;
  }
  .care-large .booking-dialog .book-slots {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .care-large .booking-dialog .book-week {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }
  .care-large .booking-dialog .book-week button {
    min-height: 58px;
    gap: 0;
    padding: 4px 0;
    line-height: 1.22;
  }
  .care-large .care-app nav a {
    font-size: 14px;
  }
}
@media screen and (max-width: 365px) {
  .care-large .booking-dialog .book-depts {
    font-size: 17px;
    grid-template-columns: repeat(auto-fit, minmax(5.4em, 1fr));
  }
  .care-large .care-app > header button.large-type {
    margin-right: 7px;
    padding-inline: 8px;
    font-size: 16px;
  }
  .care-large .care-app > header b {
    font-size: 16px;
  }
  .care-large .care-app > header img {
    width: 25px;
  }
}
</style>
