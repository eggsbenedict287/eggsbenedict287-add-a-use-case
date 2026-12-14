<template>
  <el-card class="page-container">
    <template #header>
      <div class="header">
        <span
          >Submit Peer Evaluations for week:
          <el-tag type="primary" style="font-size: 14px; font-weight: bold">{{
            previousWeekRange
          }}</el-tag></span
        >
      </div>
      <div style="margin-top: 10px">
        <span>
          The default score for each criterion is 10. You can change it to a value between 0 and 10.
        </span>
        <!-- Remind the user that "You have NOT submitted the evaluation" -->
        <el-tag
          v-if="isNewSubmission"
          data-cy="evaluations-not-submitted"
          type="danger"
          style="font-size: 14px; font-weight: bold"
          >You have NOT submitted the evaluation. Click the "Submit" button.</el-tag
        >
      </div>
    </template>
    <!-- Evaluation Table, adding height can fix the table header -->
    <el-table
      :data="peerEvalutions"
      style="width: 100%"
      stripe
      border
      height="600"
      v-loading="loading"
      scrollbar-always-on
    >
      <el-table-column
        label="Student Name"
        prop="evaluateeName"
        min-width="100"
        fixed
      ></el-table-column>
      <el-table-column v-for="criterion in criteria" :key="criterion.criterionId" min-width="150">
        <template #header>
          <el-tooltip effect="dark" :content="criterion.criterion" placement="top">
            <span>{{ criterion.description }}</span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <div style="display: flex; justify-content: center; align-items: center">
            <el-input-number
              v-model="
                row.ratings.find((r: Rating) => r.criterionId === criterion.criterionId).actualScore
              "
              :min="0"
              :max="criterion.maxScore"
              :step="1"
              controls-position="right"
              style="width: 80px"
            />
          </div>
        </template>
      </el-table-column>
      <el-table-column min-width="200px">
        <template #header>
          <el-tooltip
            effect="dark"
            content="Public comments are available to the evaluatee."
            placement="top"
          >
            <span>Public Comment</span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <el-input
            v-model="row.publicComment"
            type="textarea"
            :rows="5"
            placeholder="Enter public comment"
            max-length="255"
            show-word-limit
          />
        </template>
      </el-table-column>
      <el-table-column min-width="200px">
        <template #header>
          <el-tooltip
            effect="dark"
            content="Private comments are ONLY available to the instructor."
            placement="top"
          >
            <span>Private Comment</span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <el-input
            v-model="row.privateComment"
            type="textarea"
            :rows="5"
            placeholder="Enter private comment"
            max-length="255"
            show-word-limit
          />
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="No data is available." />
      </template>
    </el-table>
    <!-- submit button on the right side-->
    <div v-if="hasRows" style="display: flex; justify-content: flex-end">
      <el-button
        type="primary"
        data-cy="evaluations-submit"
        @click="savePeerEvaluations"
        v-if="isNewSubmission"
        :loading="isLoading"
        >Submit</el-button
      >
      <el-button
        type="warning"
        data-cy="evaluations-update"
        @click="savePeerEvaluations"
        :loading="isLoading"
        v-else
        >Update</el-button
      >
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { findStudentsByTeamId } from '@/apis/student'
import type { Student, FindStudentByTeamIdResponse } from '@/apis/student/types'
import { findSectionById } from '@/apis/section'
import { findRubricById } from '@/apis/rubric'
import type { FindRubricByIdResponse, Criterion } from '@/apis/rubric/types'
import { getPreviousWeek, getPreviousWeekRange } from '@/utils/week'
import { useUserInfoStore } from '@/stores/userInfo'
import type { FindSectionByIdResponse } from '@/apis/section/types'
import {
  submitEvaluation,
  getEvaluationsByEvaluatorIdAndWeek,
  updateEvaluation,
  sendPeerEvaluationSubmissionConfirmationEmail
} from '@/apis/evaluation'
import { ElMessage } from 'element-plus'
import type {
  FetchPeerEvaluationsResponse,
  PeerEvaluation,
  Rating,
  SubmitPeerEvaluationResponse,
  UpdatePeerEvaluationResponse
} from '@/apis/evaluation/types'

const previousWeek = ref<string>('')
const previousWeekRange = ref<string>('')

const peerEvalutions = ref<PeerEvaluation[]>()

const loading = ref<boolean>(false)

// The form has at least one peer evaluation to save; with none (no teammate to evaluate), it offers no save at all
const hasRows = computed(() => (peerEvalutions.value?.length ?? 0) > 0)

// A new submission while any row is not yet saved; otherwise an update
const isNewSubmission = computed(
  () => peerEvalutions.value?.some((evaluation) => evaluation.evaluationId === undefined) ?? false
)

// Set when the student saves a new submission, and cleared once its confirmation email is sent. The email goes when
// no row is left unsaved, which may be only after a retry if part of the first save failed.
let confirmationOwed = false

const teamId = ref<number>(NaN) // Team ID of the student

const students = ref<Student[]>([]) // Students on the same team
const sectionId = ref<number>() // Section ID of the team
const criteria = ref<Criterion[]>([]) // Criteria used for peer evaluations
const isLoading = ref(false)

const userInfoStore = useUserInfoStore() // Need team ID to search for students

// Load data when the component is mounted
onMounted(async () => {
  previousWeek.value = getPreviousWeek()
  previousWeekRange.value = getPreviousWeekRange()
  teamId.value = (userInfoStore.userInfo as Student).teamId as number
  if (!teamId.value) {
    ElMessage.error('You have not been assigned a team yet.')
    return
  }
  await loadStudents()
  sectionId.value = (userInfoStore.userInfo as Student).sectionId
  await loadCriteria()
  loading.value = true
  try {
    await prepareStartingPeerEvaluations()
  } finally {
    loading.value = false
  }
})

// Load the students on the same team
async function loadStudents() {
  const result: FindStudentByTeamIdResponse = await findStudentsByTeamId(teamId.value)
  students.value = result.data
}

// Load criteria information
async function loadCriteria() {
  const sectionResult: FindSectionByIdResponse = await findSectionById(sectionId.value as number)
  const rubricResult: FindRubricByIdResponse = await findRubricById(
    sectionResult.data.rubricId as number
  )
  criteria.value = rubricResult.data.criteria!
}

// A blank peer evaluation of one teammate, every criterion at the default score
function newPeerEvaluationOf(student: Student): PeerEvaluation {
  return {
    week: previousWeek.value,
    evaluatorId: (userInfoStore.userInfo as Student).id as number,
    evaluateeId: student.id as number,
    evaluateeName: `${student.firstName} ${student.lastName}`,
    ratings: criteria.value.map((criterion) => ({
      criterionId: criterion.criterionId as number,
      criterion: criterion.criterion,
      actualScore: 10 // Default score, can be changed by the user
    })),
    publicComment: '',
    privateComment: ''
  }
}

// Build the form: every peer evaluation already submitted this week, as saved, then one unsaved row per teammate
// whose account is active and who has none yet. No new peer evaluation of a deactivated student may be submitted
// (BR-deactivated-student), but one of her already submitted stays editable. A row whose save failed (`failed`) is
// kept as typed: an update that failed replaces the server's copy of that evaluation, and a submission that failed
// replaces the blank row of its teammate.
async function prepareStartingPeerEvaluations(failed: PeerEvaluation[] = []) {
  const result: FetchPeerEvaluationsResponse = await getEvaluationsByEvaluatorIdAndWeek(
    (userInfoStore.userInfo as Student).id as number,
    previousWeek.value
  )
  const saved = result.data
  const notYetEvaluated = students.value.filter(
    (student) =>
      student.enabled !== false &&
      !saved.some((evaluation) => evaluation.evaluateeId === student.id)
  )
  peerEvalutions.value = [
    ...saved.map(
      (evaluation) =>
        failed.find((row) => row.evaluationId === evaluation.evaluationId) ?? evaluation
    ),
    ...notYetEvaluated.map(
      (student) =>
        failed.find((row) => row.evaluationId === undefined && row.evaluateeId === student.id) ??
        newPeerEvaluationOf(student)
    )
  ]
}

// Submit or update the peer evaluations: a row not yet saved is submitted, a saved one is updated. If any of them
// fails (say a teammate was deactivated after the form loaded, so the server refuses a new evaluation of her), the
// rest are still saved, and the form is rebuilt from the server so that a retry updates what was saved rather than
// submitting it again. The server's own message is already shown by the request interceptor.
async function savePeerEvaluations() {
  if (!peerEvalutions.value || peerEvalutions.value.length === 0 || isLoading.value) return
  const rows = peerEvalutions.value
  if (isNewSubmission.value) confirmationOwed = true
  let allSaved = false

  isLoading.value = true
  try {
    const results = await Promise.allSettled(
      rows.map((evaluation) =>
        evaluation.evaluationId === undefined
          ? submitEvaluation(evaluation)
          : updateEvaluation(evaluation)
      )
    )
    const failed = rows.filter((_, i) => results[i]!.status === 'rejected')
    if (failed.length === 0) {
      peerEvalutions.value = results.map(
        (result) =>
          (
            result as PromiseFulfilledResult<
              SubmitPeerEvaluationResponse | UpdatePeerEvaluationResponse
            >
          ).value.data
      )
      allSaved = true
    } else {
      await loadStudents()
      await prepareStartingPeerEvaluations(failed)
      ElMessage.warning(
        `${failed.length} of ${rows.length} peer evaluations could not be saved. ` +
          'The others were saved. Review the form and try again.'
      )
    }
  } finally {
    isLoading.value = false
  }

  // The submission is complete once no row is left unsaved, whether every save succeeded or the only rows that
  // failed were dropped from the form (a teammate deactivated after it loaded)
  const submissionCompleted = confirmationOwed && hasRows.value && !isNewSubmission.value
  if (allSaved) {
    ElMessage.success(
      submissionCompleted
        ? 'Peer evaluations submitted successfully'
        : 'Peer evaluations updated successfully'
    )
  }
  if (!submissionCompleted) return
  confirmationOwed = false
  // Send a submission confirmation email to the submitter
  await sendPeerEvaluationSubmissionConfirmationEmail(previousWeekRange.value)
  ElMessage.success('A confirmation email has been sent to you.')
}
</script>

<style lang="scss" scoped>
.page-container {
  min-height: 100%;
  box-sizing: border-box;
  .header {
    display: flex;
    align-items: center;
    gap: 20px;
  }
}
</style>
