// Example requests of the custom request page, showing what a request can express. Each credential names its
// claims by their claims path pointers, which are checked; optional or alternative claims and sets of credentials
// are as the form holds them, the sets referencing the credentials by their IDs.

const MDL = 'org.iso.18013.5.1'
const PID = 'eu.europa.ec.eudi.pid.1'

// ISO/IEC DIS 18013-5:2026, 10.2.5: purposes of use cases
const IDENTITY_VERIFICATION = 1
const DRIVING_PRIVILEGE_VERIFICATION = 2
const AGE_VERIFICATION = 3

export const requestExamples = [
    {
        label: 'mDL: age over 18, or else the birth date',
        description: 'Alternative claims: age_over_18 is preferred, birth_date accepted.',
        credentials: [{
            id: 'mdl', schemeType: 'org.iso.18013.5.1.mDL', representation: 'ISO_MDOC', claims: [],
            extraClaims: {type: 'alternatives', options: [[[MDL, 'age_over_18']], [[MDL, 'birth_date']]]},
        }],
        sets: [{required: true, purpose: AGE_VERIFICATION, options: [['mdl']]}],
    },
    {
        label: 'PID with its birth names, if available',
        description: 'Optional claims of an SD-JWT VC: presented only if the PID contains them all.',
        credentials: [{
            id: 'pid', schemeType: 'urn:eudi:pid:1', representation: 'SD_JWT',
            claims: [['family_name'], ['given_name']],
            extraClaims: {type: 'optional', claims: [['birth_family_name'], ['birth_given_name']]},
        }],
    },
    {
        label: 'PID or mDL',
        description: 'A credential set with two options: the names and birth date of either credential.',
        credentials: [
            {
                id: 'pid', schemeType: PID, representation: 'ISO_MDOC',
                claims: [[PID, 'family_name'], [PID, 'given_name'], [PID, 'birth_date']],
            },
            {
                id: 'mdl', schemeType: 'org.iso.18013.5.1.mDL', representation: 'ISO_MDOC',
                claims: [[MDL, 'family_name'], [MDL, 'given_name'], [MDL, 'birth_date']],
            },
        ],
        sets: [{required: true, purpose: IDENTITY_VERIFICATION, options: [['pid'], ['mdl']]}],
    },
    {
        label: 'PID, and optionally the portrait of an mDL',
        description: 'A required and an optional credential set, each with its purpose.',
        credentials: [
            {id: 'pid', schemeType: PID, representation: 'ISO_MDOC', claims: [[PID, 'family_name'], [PID, 'given_name']]},
            {id: 'mdl', schemeType: 'org.iso.18013.5.1.mDL', representation: 'ISO_MDOC', claims: [[MDL, 'portrait']]},
        ],
        sets: [
            {required: true, purpose: IDENTITY_VERIFICATION, options: [['pid']]},
            {required: false, purpose: DRIVING_PRIVILEGE_VERIFICATION, options: [['mdl']]},
        ],
    },
]
