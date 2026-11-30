import ValidationReportComp from './validation-report-comp.js'

// The purposes of use cases ISO/IEC DIS 18013-5:2026, 10.2.5 defines, by their code of the controller ISO
const ISO_PURPOSES = {1: 'identity verification', 2: 'driving privilege verification', 3: 'age verification'}

export default {
    components: {
        ValidationReportComp,
    },
    props: {
        loginList: {},
        config: { default: () => ({ schemeTypes: [] }) },
        expandable: { default: false }
    },
    emits: [
        'toggleDetails'
    ],
    setup: function (props) {
        function isSet(value) {
            return value && value != "data:image;base64,null"
        }

        // Type metadata for the credential, matched by credentialType (vct for SD-JWT, docType for ISO mdoc).
        function schemeFor(credential) {
            return props.config.schemeTypes?.find(s => s.value === credential.credentialType)
        }

        // Translated scheme name, falling back to the raw credentialType.
        function schemeLabel(credential) {
            return schemeFor(credential)?.label || credential.credentialType || 'Credential'
        }

        // Translated claim description, falling back to the raw claim key: a key of the shown claims is a top-level
        // claim, or a data element of an mdoc, whose claims are shown without their name spaces.
        function claimLabel(credential, key) {
            const isTopLevel = path => path.length === 1 || (path.length === 2 && isMdoc(credential))
            return schemeFor(credential)?.attributes
                ?.find(a => isTopLevel(a.path) && a.path[a.path.length - 1] === key)?.label || key
        }

        function isMdoc(credential) {
            return schemeFor(credential)?.validRepresentations?.includes('ISO_MDOC') === true
        }

        // The claims of an accepted credential; a rejected one has none.
        function claimsOf(credential) {
            return credential.allFields || {}
        }

        function isAccepted(credential) {
            return credential.decision === 'ACCEPTED'
        }

        function hasClaims(credential) {
            return Object.keys(claimsOf(credential)).length > 0
        }

        // e.g. "required, for age verification"
        function setDescription(set) {
            const purposes = Object.entries(set.purposeHints || {})
                .map(([controller, code]) => controller === 'org.iso.jtc1.sc17' && ISO_PURPOSES[code]
                    ? ISO_PURPOSES[code] : `purpose ${code} of ${controller}`)
            return [set.required ? 'required' : 'optional', ...purposes.map(it => `for ${it}`)].join(', ')
        }

        function credentialJson(credential) {
            return JSON.stringify(claimsOf(credential), null, 2)
        }

        return {
            isSet,
            schemeLabel,
            claimLabel,
            claimsOf,
            isAccepted,
            hasClaims,
            credentialJson,
            setDescription,
        }
    },
    template: `
<div>
  <p v-if="loginList.length == 0">There are no recent authentication results.</p>

  <transition-group tag="div" name="fade" class="row mb-2">

      <div v-for="item in loginList" :key="item.timestamp" class="col-12">
          <div class="row g-0 border rounded overflow-hidden flex-md-row mb-4 shadow-sm bg-white">
           <div v-if="item.presentationError != null">
                <p><span class="row alert alert-danger" role="alert">
                  <h4>Presentation error</h4>
                  <span> {{ item.presentationError }}</span>
                </span></p>
              </div>
              <div v-if="isSet(item.imageDataBase64)" class="col-lg-4 text-bg-dark" style="text-align: center">
                  <img style="max-height: 400px;max-width: 100%" :src="item.imageDataBase64"/>
              </div>
              <div :class="isSet(item.imageDataBase64) ? 'col-lg-8' : 'col-lg-12'"
                   class="p-4 d-flex flex-column position-static">
                  <div class="foldout mb-1" :class="(!expandable || item.showDetails) ? '' : 'foldout-preview'">
                      <div v-if="expandable && !item.showDetails" class="foldout-button">
                          <button type="button" class="btn btn-outline-secondary btn-sm"
                                  @click="toggleDetails(item)">
                              More Details
                              <i class="bi-caret-down-fill"></i>
                          </button>
                      </div>
                      <div v-if="expandable && item.showDetails" class="foldout-button">
                          <button type="button" class="btn btn-outline-secondary btn-sm"
                                  @click="toggleDetails(item)">
                              Less Details
                              <i class="bi-caret-up-fill"></i>
                          </button>
                      </div>

                      <div v-if="item.credentialSets" class="border rounded p-2 my-3">
                          <h4 class="h6">Credential sets</h4>
                          <div v-for="(set, index) in item.credentialSets" :key="index" class="small mb-1">
                              <span class="fw-semibold">Set {{ index + 1 }}</span>
                              <span class="text-body-secondary"> ({{ setDescription(set) }}): </span>
                              <span v-if="set.satisfiedOption != null">
                                  option {{ set.satisfiedOption + 1 }} presented,
                                  <span class="text-primary font-monospace">{{ set.options[set.satisfiedOption].join(', ') }}</span>
                              </span>
                              <span v-else class="text-body-secondary">no option presented</span>
                          </div>
                      </div>

                      <div v-for="(credential, key) in item.credentials" :key="key"
                           class="border rounded p-2 bg-light my-3">
                          <h4>{{ schemeLabel(credential) }}</h4>
                          <div v-if="credential.queryId" class="text-body-secondary small mb-2">
                              Answers credential query '{{ credential.queryId }}'
                          </div>
                          <div v-if="isAccepted(credential)"
                               class="alert alert-success d-flex align-items-center" role="alert">
                              <i class="bi bi-shield-check fs-3 me-3"></i>
                              <strong>Accepted: every required check passed</strong>
                          </div>
                          <div v-else class="alert alert-danger d-flex align-items-center" role="alert">
                              <i class="bi bi-shield-x fs-3 me-3"></i>
                              <div>
                                  <strong>Rejected, so no claims are shown</strong>
                                  <div v-if="credential.error" class="text-break">{{ credential.error }}</div>
                              </div>
                          </div>
                          <p v-for="(value, claimKey) in claimsOf(credential)" :key="claimKey"
                             class="text-break mb-1">
                              <span class="fw-semibold">{{ claimLabel(credential, claimKey) }}: </span>
                              <span v-if="claimKey == 'portrait' || claimKey == 'signature_usual_mark'"
                                    class="text-truncate d-inline-block" style="max-width: 100%">{{ value }}</span>
                              <span v-else>{{ value }}</span>
                          </p>
                          <details v-if="hasClaims(credential)" class="mt-2">
                              <summary class="text-body-secondary" style="cursor: pointer">Credential details (JSON)</summary>
                              <pre class="border rounded bg-body-tertiary p-2 mt-2 mb-0"
                                   style="white-space: pre-wrap; word-break: break-word">{{ credentialJson(credential) }}</pre>
                          </details>
                      </div>
                      <div v-if="item.validation" class="my-3">
                          <h4>Validation of the Wallet response</h4>
                          <p class="text-body-secondary small">
                              Every check of the response, its presentations, their credentials, and the status lists
                              of those, under the policy of this relying party.
                          </p>
                          <validation-report-comp :node="item.validation"></validation-report-comp>
                      </div>
                      <div class="foldout-fade"></div>
                  </div>
                  <div class="text-body-tertiary mb-1">Authenticated {{ item.expiredTime }} ago</div>
              </div>
          </div>
      </div>

  </transition-group>
</div>
`
}
