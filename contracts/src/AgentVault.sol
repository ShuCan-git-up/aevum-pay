// SPDX-License-Identifier: MIT
pragma solidity 0.8.24;

import {IERC20} from "@openzeppelin/contracts/token/ERC20/IERC20.sol";
import {SafeERC20} from "@openzeppelin/contracts/token/ERC20/utils/SafeERC20.sol";
import {ReentrancyGuard} from "@openzeppelin/contracts/utils/ReentrancyGuard.sol";
import {Pausable} from "@openzeppelin/contracts/utils/Pausable.sol";
import {InvoicePayment} from "./InvoicePayment.sol";

/// @title AgentVault
/// @notice A spending vault that lets an AI agent pay Aevum Pay invoices on the owner's behalf,
/// within on-chain limits. The owner deposits tUSD8 and gives each agent a scoped "session key":
/// a per-payment cap, a per-UTC-day cap, a merchant allowlist (or allow-all), and an expiry.
///
/// The agent key can only call `agentPay`. It can never withdraw, change limits, or move funds
/// anywhere except to an invoice's merchant through InvoicePayment.pay. The owner can withdraw,
/// pause and revoke at any time (withdraw also works while paused).
///
/// Payer rule: InvoicePayment checks `inv.payer == msg.sender`, and here msg.sender is the vault.
/// Invoices the agent should pay must therefore name this vault as the payer, or be open (payer = 0;
/// the first payment then locks the payer to this vault).
contract AgentVault is ReentrancyGuard, Pausable {
    using SafeERC20 for IERC20;

    struct AgentPolicy {
        bool active;
        bool allowAllMerchants;
        uint64 expiresAt; // unix seconds; the key stops working after this
        uint64 spentDay; // UTC day index (timestamp / 1 days) that `spentToday` belongs to
        uint128 maxPerPayment;
        uint128 dailyCap;
        uint128 spentToday;
    }

    IERC20 public immutable token;
    InvoicePayment public immutable invoicePayment;
    address public immutable owner;

    mapping(address agent => AgentPolicy policy) private _policies;
    mapping(address agent => mapping(address merchant => bool allowed)) public merchantAllowed;
    address[] private _agentList;
    mapping(address agent => bool seen) private _known;

    event Deposited(address indexed from, uint256 amount);
    event Withdrawn(address indexed to, uint256 amount);
    event AgentConfigured(
        address indexed agent, uint256 maxPerPayment, uint256 dailyCap, uint64 expiresAt, bool allowAllMerchants
    );
    event AgentRevoked(address indexed agent);
    event MerchantAllowlistSet(address indexed agent, address indexed merchant, bool allowed);
    event AgentPaid(
        address indexed agent, uint256 indexed invoiceId, address indexed merchant, uint256 amount, bytes32 memoHash
    );

    error NotOwner();
    error ZeroAddress();
    error InvalidAmount();
    error InvalidPolicy();
    error NotAgent(address caller);
    error AgentExpired(address agent, uint64 expiresAt);
    error OverPerPaymentCap(uint256 amount, uint256 cap);
    error OverDailyCap(uint256 amount, uint256 remainingToday);
    error MerchantNotAllowed(address merchant);
    error InvoiceNotPayable(uint256 invoiceId, uint8 status);
    error PayerMismatch(uint256 invoiceId, address payer);
    error Overpayment(uint256 invoiceId, uint256 amount, uint256 remaining);
    error PartialNotAllowed(uint256 invoiceId);
    error InsufficientVaultBalance(uint256 amount, uint256 balance);

    modifier onlyOwner() {
        if (msg.sender != owner) revert NotOwner();
        _;
    }

    /// @param initialAgent optional (address(0) = none). Lets a deployer hand the owner a ready vault.
    constructor(
        IERC20 token_,
        InvoicePayment invoicePayment_,
        address owner_,
        address initialAgent,
        uint128 maxPerPayment,
        uint128 dailyCap,
        uint64 expiresAt,
        bool allowAllMerchants,
        address[] memory merchants
    ) {
        if (address(token_) == address(0) || address(invoicePayment_) == address(0) || owner_ == address(0)) {
            revert ZeroAddress();
        }
        if (address(invoicePayment_.token()) != address(token_)) revert InvalidPolicy();
        token = token_;
        invoicePayment = invoicePayment_;
        owner = owner_;
        if (initialAgent != address(0)) {
            _setAgent(initialAgent, maxPerPayment, dailyCap, expiresAt, allowAllMerchants);
            for (uint256 i = 0; i < merchants.length; i++) {
                _setMerchant(initialAgent, merchants[i], true);
            }
        }
    }

    // ---------------------------------------------------------------- owner

    /// @notice Anyone may top up the vault (pull via transferFrom; approve first).
    /// A plain ERC-20 transfer to the vault address also works.
    function deposit(uint256 amount) external nonReentrant {
        if (amount == 0) revert InvalidAmount();
        token.safeTransferFrom(msg.sender, address(this), amount);
        emit Deposited(msg.sender, amount);
    }

    /// @notice Owner pulls funds out. Works while paused so a pause never traps money.
    function withdraw(address to, uint256 amount) external onlyOwner nonReentrant {
        if (to == address(0)) revert ZeroAddress();
        if (amount == 0) revert InvalidAmount();
        token.safeTransfer(to, amount);
        emit Withdrawn(to, amount);
    }

    function setAgent(address agent, uint128 maxPerPayment, uint128 dailyCap, uint64 expiresAt, bool allowAllMerchants)
        external
        onlyOwner
    {
        _setAgent(agent, maxPerPayment, dailyCap, expiresAt, allowAllMerchants);
    }

    function setMerchant(address agent, address merchant, bool allowed) external onlyOwner {
        _setMerchant(agent, merchant, allowed);
    }

    function revokeAgent(address agent) external onlyOwner {
        _policies[agent].active = false;
        emit AgentRevoked(agent);
    }

    function pause() external onlyOwner {
        _pause();
    }

    function unpause() external onlyOwner {
        _unpause();
    }

    // ---------------------------------------------------------------- agent

    /// @notice Pay `amount` of invoice `invoiceId` from the vault. Only an active, unexpired agent key,
    /// within its caps, to an allowlisted merchant. `memoHash` is e.g. keccak256 of the instruction text.
    function agentPay(uint256 invoiceId, uint256 amount, bytes32 memoHash) external nonReentrant whenNotPaused {
        // ---- Checks: agent policy
        AgentPolicy storage p = _policies[msg.sender];
        if (!p.active) revert NotAgent(msg.sender);
        if (block.timestamp > p.expiresAt) revert AgentExpired(msg.sender, p.expiresAt);
        if (amount == 0) revert InvalidAmount();
        if (amount > p.maxPerPayment) revert OverPerPaymentCap(amount, p.maxPerPayment);
        uint64 today = uint64(block.timestamp / 1 days);
        uint256 spent = p.spentDay == today ? p.spentToday : 0;
        uint256 left = p.dailyCap > spent ? p.dailyCap - spent : 0;
        if (amount > left) revert OverDailyCap(amount, left);

        // ---- Checks: invoice (read from InvoicePayment; getInvoice reports Expired dynamically)
        InvoicePayment.Invoice memory inv = invoicePayment.getInvoice(invoiceId);
        if (!p.allowAllMerchants && !merchantAllowed[msg.sender][inv.merchant]) revert MerchantNotAllowed(inv.merchant);
        if (inv.status != InvoicePayment.Status.Pending && inv.status != InvoicePayment.Status.PartiallyPaid) {
            revert InvoiceNotPayable(invoiceId, uint8(inv.status));
        }
        if (inv.payer != address(0) && inv.payer != address(this)) revert PayerMismatch(invoiceId, inv.payer);
        uint256 remaining = uint256(inv.amount) - uint256(inv.paidAmount);
        if (amount > remaining) revert Overpayment(invoiceId, amount, remaining);
        if (!inv.allowPartial && amount != remaining) revert PartialNotAllowed(invoiceId);
        uint256 bal = token.balanceOf(address(this));
        if (amount > bal) revert InsufficientVaultBalance(amount, bal);

        // ---- Effects
        p.spentDay = today;
        p.spentToday = uint128(spent + amount);

        // ---- Interactions: approve exactly this amount, pay, then reset the allowance to zero.
        token.forceApprove(address(invoicePayment), amount);
        invoicePayment.pay(invoiceId, amount);
        token.forceApprove(address(invoicePayment), 0);

        emit AgentPaid(msg.sender, invoiceId, inv.merchant, amount, memoHash);
    }

    // ---------------------------------------------------------------- views

    function policyOf(address agent) external view returns (AgentPolicy memory) {
        return _policies[agent];
    }

    function spentToday(address agent) public view returns (uint256) {
        AgentPolicy storage p = _policies[agent];
        return p.spentDay == uint64(block.timestamp / 1 days) ? p.spentToday : 0;
    }

    function remainingToday(address agent) external view returns (uint256) {
        uint256 cap = _policies[agent].dailyCap;
        uint256 spent = spentToday(agent);
        return cap > spent ? cap - spent : 0;
    }

    function agents() external view returns (address[] memory) {
        return _agentList;
    }

    function balance() external view returns (uint256) {
        return token.balanceOf(address(this));
    }

    // ---------------------------------------------------------------- internal

    function _setAgent(address agent, uint128 maxPerPayment, uint128 dailyCap, uint64 expiresAt, bool allowAll)
        private
    {
        if (agent == address(0)) revert ZeroAddress();
        if (maxPerPayment == 0 || dailyCap == 0 || maxPerPayment > dailyCap || expiresAt <= block.timestamp) {
            revert InvalidPolicy();
        }
        AgentPolicy storage p = _policies[agent];
        p.active = true;
        p.allowAllMerchants = allowAll;
        p.expiresAt = expiresAt;
        p.maxPerPayment = maxPerPayment;
        p.dailyCap = dailyCap;
        if (!_known[agent]) {
            _known[agent] = true;
            _agentList.push(agent);
        }
        emit AgentConfigured(agent, maxPerPayment, dailyCap, expiresAt, allowAll);
    }

    function _setMerchant(address agent, address merchant, bool allowed) private {
        if (agent == address(0) || merchant == address(0)) revert ZeroAddress();
        merchantAllowed[agent][merchant] = allowed;
        emit MerchantAllowlistSet(agent, merchant, allowed);
    }
}
